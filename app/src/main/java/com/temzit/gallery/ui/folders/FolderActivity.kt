package com.temzit.gallery.ui.folders

import android.app.Activity
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.data.media.MediaSort
import com.temzit.gallery.data.media.MediaListItem
import com.temzit.gallery.data.media.MediaStoreSource
import com.temzit.gallery.ui.common.SearchPill
import com.temzit.gallery.ui.photos.PhotosAdapter
import com.temzit.gallery.util.ShareHelper
import com.temzit.gallery.util.toast
import com.temzit.gallery.util.applyTopInset
import com.temzit.gallery.ui.viewer.ViewerActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class FolderActivity : AppCompatActivity() {

    private val viewModel: FolderViewModel by viewModels()
    private var dragSelecting = false

    private var pendingDeleteIds: List<Long> = emptyList()

    private val deleteLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.markDeleted(pendingDeleteIds)
            toast(getString(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.moved_to_trash else R.string.deleted))
        }
        pendingDeleteIds = emptyList()
        viewModel.clearSelection()
    }

    private val mediaObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            viewModel.notifyChanged()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_folder)

        val bucketIds = intent.getLongArrayExtra(EXTRA_BUCKET_IDS)?.toList()
            ?: intent.getLongExtra(EXTRA_BUCKET_ID, Long.MIN_VALUE)
                .takeIf { it != Long.MIN_VALUE }?.let { listOf(it) }
        viewModel.bucketIds = bucketIds
        viewModel.scope = intent.getStringExtra(EXTRA_SCOPE)

        // Keep the floating search bar above the keyboard.
        val folderRoot = (findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)
        val rootBottom = folderRoot.paddingBottom
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(folderRoot) { v, insets ->
            val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, rootBottom + ime.bottom)
            insets
        }
        val toolbarRow = findViewById<View>(R.id.folder_toolbar_row)
        toolbarRow.applyTopInset()
        findViewById<TextView>(R.id.folder_title).text = intent.getStringExtra(EXTRA_NAME) ?: ""
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }

        val adapter = PhotosAdapter(
            onClick = { item ->
                if (viewModel.selection.value.isNotEmpty()) viewModel.toggleSelect(item)
                else ViewerActivity.start(
                    this, false, bucketIds, item.id,
                    com.temzit.gallery.data.media.Scope.wrap(viewModel.scope, viewModel.query.value), viewModel.sort.value,
                    com.temzit.gallery.data.media.MediaFilter.ALL, false
                )
            },
            onLongClick = { dragSelecting = true; viewModel.toggleSelect(it) }
        )
        val recycler = findViewById<RecyclerView>(R.id.recycler)
        val grid = GridLayoutManager(this, PhotosAdapter.SPAN_COUNT)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                val t = adapter.getItemViewType(position)
                return if (t == PhotosAdapter.TYPE_HEADER || t == PhotosAdapter.TYPE_PERSON_HEADER)
                    grid.spanCount else 1
            }
        }
        recycler.layoutManager = grid
        var tileDp = 120
        com.temzit.gallery.ui.common.AdaptiveGrid.bind(recycler, grid, { tileDp }) { adapter.spanCount = it }
        recycler.setHasFixedSize(true)
        recycler.setItemViewCacheSize(24)
        recycler.adapter = adapter

        recycler.addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> if (dragSelecting) {
                        val child = rv.findChildViewUnder(e.x, e.y)
                        val pos = child?.let { rv.getChildAdapterPosition(it) }
                            ?: RecyclerView.NO_POSITION
                        if (pos != RecyclerView.NO_POSITION) {
                            val entry = adapter.snapshot().items.getOrNull(pos) as? MediaListItem.Entry
                            if (entry != null && !viewModel.selection.value.contains(entry.item)) {
                                viewModel.toggleSelect(entry.item)
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragSelecting = false
                }
                return false
            }

            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {}
            override fun onRequestDisallowInterceptTouchEvent(disallow: Boolean) {}
        })

        val selectionBar = findViewById<View>(R.id.selection_bar)
        selectionBar.applyTopInset()
        val selectionCount = findViewById<TextView>(R.id.selection_count)
        findViewById<ImageButton>(R.id.btn_close_selection).setOnClickListener {
            viewModel.clearSelection()
        }
        // The tag button reflects the selection: struck-through phone when everything
        // selected is already counted as a screenshot (tap removes it), plain phone
        // otherwise (tap files it into the collection).
        val btnTagScreens = findViewById<ImageButton>(R.id.btn_tag_screens)
        var tagIsRemove = viewModel.scope == com.temzit.gallery.data.media.Scope.SCREENS
        fun paintTagButton() {
            btnTagScreens.setImageResource(if (tagIsRemove) R.drawable.ic_screenshot_off else R.drawable.ic_screenshot)
            btnTagScreens.contentDescription = getString(if (tagIsRemove)
                R.string.tag_screenshots_remove else R.string.tag_screenshots_add)
        }
        paintTagButton()
        btnTagScreens.setOnClickListener {
            val ids = viewModel.selectedIds()
            if (ids.isEmpty()) return@setOnClickListener
            val add = !tagIsRemove
            lifecycleScope.launch {
                withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val det = com.temzit.gallery.data.media.ScreenshotDetector(this@FolderActivity)
                    if (add) det.addManual(ids) else det.removeManual(ids)
                }
                toast(getString(if (add) R.string.tagged_screenshots else R.string.untagged_screenshots))
                viewModel.clearSelection()
                viewModel.notifyChanged()
            }
        }
        findViewById<ImageButton>(R.id.btn_share).setOnClickListener {
            ShareHelper.share(this, viewModel.selection.value.map { it.uri })
            viewModel.clearSelection()
        }
        findViewById<ImageButton>(R.id.btn_delete).setOnClickListener {
            val count = viewModel.selection.value.size
            if (count == 0) return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setTitle(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.trash_confirm_title else R.string.delete_confirm_title)
                .setMessage(getString(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.trash_confirm_message else R.string.delete_confirm_message, count))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ -> requestDelete() }
                .show()
        }

        val searchInput = findViewById<EditText>(R.id.search_input)
        searchInput.doAfterTextChanged { viewModel.query.value = it?.toString().orEmpty() }
        val searchPill = findViewById<View>(R.id.search_pill)
        val toggleSearch = { SearchPill.toggle(searchPill) }
        findViewById<ImageButton>(R.id.btn_search).setOnClickListener { toggleSearch() }
        findViewById<ImageButton>(R.id.btn_search_close).setOnClickListener { toggleSearch() }

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewModel.selection.value.isNotEmpty()) {
                    viewModel.clearSelection()
                } else if (searchPill.visibility == View.VISIBLE) {
                    toggleSearch()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        findViewById<ImageButton>(R.id.btn_sort).setOnClickListener {
            val labels = arrayOf(
                getString(R.string.sort_newest), getString(R.string.sort_oldest),
                getString(R.string.sort_name), getString(R.string.sort_size)
            )
            val options = MediaSort.entries.toTypedArray()
            val checked = options.indexOf(viewModel.sort.value)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.action_sort)
                .setSingleChoiceItems(labels, checked) { dialog, which ->
                    viewModel.sort.value = options[which]
                    dialog.dismiss()
                }
                .show()
        }
        findViewById<ImageButton>(R.id.btn_view).setOnClickListener {
            tileDp = when (tileDp) { 120 -> 90; 90 -> 180; else -> 120 }
            val next = com.temzit.gallery.ui.common.AdaptiveGrid.columns(recycler.width / resources.displayMetrics.density, tileDp)
            grid.spanCount = next
            adapter.spanCount = next
            adapter.notifyDataSetChanged()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.pager.collectLatest { adapter.submitData(it) } }
                launch { viewModel.changes.collectLatest { adapter.refresh() } }
                launch {
                    viewModel.selection.collectLatest { sel ->
                        adapter.applySelection(sel)
                        adapter.selecting = sel.isNotEmpty()
                        selectionBar.visibility = if (sel.isEmpty()) View.GONE else View.VISIBLE
                        selectionCount.text = getString(R.string.selected_count, sel.size)
                        if (sel.isEmpty()) {
                            tagIsRemove = viewModel.scope == com.temzit.gallery.data.media.Scope.SCREENS
                            paintTagButton()
                        } else {
                            val shots = try {
                                withContext(kotlinx.coroutines.Dispatchers.IO) { viewModel.screenshotIds() }
                            } catch (_: Throwable) { null }
                            if (shots != null) {
                                tagIsRemove = sel.all { it.id in shots }
                                paintTagButton()
                            }
                        }
                        // The selection bar is a root-level overlay covering the
                        // single toolbar row; nothing underneath moves.
                    }
                }
                launch {
                    adapter.loadStateFlow.collectLatest { states ->
                        val err = states.refresh as? LoadState.Error
                        val empty = (states.refresh is LoadState.NotLoading && adapter.itemCount == 0) || err != null
                        findViewById<View>(R.id.empty_view).visibility =
                            if (empty) View.VISIBLE else View.GONE
                        findViewById<TextView>(R.id.empty_text).text =
                            if (err != null) getString(R.string.empty_error,
                                err.error.javaClass.simpleName + ": " + (err.error.message ?: ""))
                            else getString(R.string.empty_photos)
                    }
                }
            }
        }
    }

    private fun requestDelete() {
        lifecycleScope.launch {
            pendingDeleteIds = viewModel.selectedIds()
            when (val outcome = viewModel.deleteSelected()) {
                is MediaStoreSource.DeleteOutcome.NeedsApproval ->
                    deleteLauncher.launch(IntentSenderRequest.Builder(outcome.sender).build())
                is MediaStoreSource.DeleteOutcome.Deleted -> {
                    viewModel.markDeleted(pendingDeleteIds)
                    pendingDeleteIds = emptyList()
                    toast(getString(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.moved_to_trash else R.string.deleted))
                    viewModel.clearSelection()
                }
                MediaStoreSource.DeleteOutcome.Failed -> {
                    pendingDeleteIds = emptyList()
                    toast(getString(R.string.delete_failed))
                    viewModel.clearSelection()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL), true, mediaObserver)
        contentResolver.registerContentObserver(android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL), true, mediaObserver)
        viewModel.notifyChanged()
        contentResolver.registerContentObserver(
            android.provider.MediaStore.Files.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL), true, mediaObserver
        )
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(mediaObserver)
        super.onStop()
    }

    companion object {
        const val EXTRA_BUCKET_ID = "bucket_id"
        const val EXTRA_BUCKET_IDS = "bucket_ids"
        const val EXTRA_NAME = "name"
        const val EXTRA_SCOPE = "scope"
    }
}
