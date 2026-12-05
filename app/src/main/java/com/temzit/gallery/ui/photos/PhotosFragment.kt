package com.temzit.gallery.ui.photos

import android.app.Activity
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.data.media.MediaListItem
import com.temzit.gallery.data.media.MediaSort
import com.temzit.gallery.data.media.MediaStoreSource
import com.temzit.gallery.ui.common.PermissionHelper
import com.temzit.gallery.ui.common.SearchBarHost
import com.temzit.gallery.ui.common.SearchPill
import com.temzit.gallery.ui.common.SearchToggle
import com.temzit.gallery.ui.viewer.ViewerActivity
import com.temzit.gallery.util.ShareHelper
import com.temzit.gallery.util.toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class PhotosFragment : Fragment(R.layout.fragment_photos), SearchToggle {

    private val viewModel: PhotosViewModel by viewModels()
    private var dragSelecting = false
    private lateinit var adapter: PhotosAdapter
    private lateinit var grid: GridLayoutManager

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        adapter.refresh()
        refreshGate()
    }

    private var pendingDeleteIds: List<Long> = emptyList()

    private val deleteLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.markDeleted(pendingDeleteIds)
            requireContext().toast(getString(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.moved_to_trash else R.string.deleted))
        }
        pendingDeleteIds = emptyList()
        viewModel.clearSelection()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val recycler = view.findViewById<RecyclerView>(R.id.recycler)
        val emptyView = view.findViewById<View>(R.id.empty_view)
        val emptyText = view.findViewById<TextView>(R.id.empty_text)
        val grantBtn = view.findViewById<MaterialButton>(R.id.btn_grant)
        val selectionBar = view.findViewById<View>(R.id.selection_bar)
        val selectionCount = view.findViewById<TextView>(R.id.selection_count)
        val searchInput = view.findViewById<EditText>(R.id.search_input)

        adapter = PhotosAdapter(
            onClick = { item ->
                if (viewModel.selection.value.isNotEmpty()) viewModel.toggleSelect(item)
                else ViewerActivity.start(
                    requireContext(), viewModel.effectiveFavoritesOnly(), null, item.id,
                    viewModel.query.value, viewModel.sort.value, viewModel.mediaFilter,
                    viewModel.applyExclusions
                )
            },
            onLongClick = { dragSelecting = true; viewModel.toggleSelect(it) }
        )

        grid = GridLayoutManager(requireContext(), PhotosAdapter.SPAN_COUNT)
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (adapter.getItemViewType(position) == PhotosAdapter.TYPE_HEADER)
                    grid.spanCount else 1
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

        searchInput.doAfterTextChanged { viewModel.query.value = it?.toString().orEmpty() }
        view.findViewById<ImageButton>(R.id.btn_more).setOnClickListener {
            com.temzit.gallery.ui.common.OverflowMenu.show(requireContext(), it)
        }
        view.findViewById<ImageButton>(R.id.btn_search).visibility = View.GONE
        view.findViewById<ImageButton>(R.id.btn_search_close).setOnClickListener { toggleSearchUi() }
        view.findViewById<ImageButton>(R.id.btn_sort).setOnClickListener {
            val options = MediaSort.entries.toTypedArray()
            val sortLabels = arrayOf(
                getString(R.string.sort_newest), getString(R.string.sort_oldest),
                getString(R.string.sort_name), getString(R.string.sort_size)
            )
            if (viewModel.isPhotosTab || viewModel.videosOnly) {
                // Favorites sits in the sort button by request: picking it filters the
                // grid to favorites; picking a sort order returns to the full library.
                val ctx = requireContext()
                val dp = ctx.resources.displayMetrics.density
                val box = android.widget.LinearLayout(ctx).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
                }
                val group = android.widget.RadioGroup(ctx)
                val dialog = MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.action_sort)
                    .setView(box)
                    .create()
                sortLabels.forEachIndexed { i, label ->
                    group.addView(com.google.android.material.radiobutton.MaterialRadioButton(ctx).apply {
                        id = View.generateViewId()
                        text = label
                        isChecked = options[i] == viewModel.sort.value
                        setOnClickListener {
                            viewModel.sort.value = options[i]
                            dialog.dismiss()
                        }
                    })
                }
                box.addView(group)
                // Favorites is its own filter, combinable with any sort order below.
                val favBox = com.google.android.material.checkbox.MaterialCheckBox(ctx).apply {
                    text = getString(R.string.favorites_label)
                    buttonDrawable = androidx.appcompat.content.res.AppCompatResources.getDrawable(ctx, R.drawable.fav_filter_button)
                    buttonTintList = android.content.res.ColorStateList.valueOf(
                        com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
                    setPaddingRelative((12 * dp).toInt(), 0, 0, 0)
                    isChecked = viewModel.favFilter.value
                    setOnCheckedChangeListener { _, on -> viewModel.favFilter.value = on }
                }
                box.addView(favBox)
                dialog.show()
            } else {
                val checked = options.indexOf(viewModel.sort.value)
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.action_sort)
                    .setSingleChoiceItems(sortLabels, checked) { dialog, which ->
                        viewModel.sort.value = options[which]
                        dialog.dismiss()
                    }
                    .show()
            }
        }
        // Group by month / year: horizontal cards instead of the grid; "all" is the default.
        val groupRecycler = view.findViewById<RecyclerView>(R.id.group_recycler)
        val groupAdapter = GroupAdapter { g, label ->
            startActivity(android.content.Intent(requireContext(), com.temzit.gallery.ui.folders.FolderActivity::class.java).apply {
                putExtra(com.temzit.gallery.ui.folders.FolderActivity.EXTRA_SCOPE, com.temzit.gallery.data.media.Scope.range(g.from, g.to))
                putExtra(com.temzit.gallery.ui.folders.FolderActivity.EXTRA_NAME, label)
            })
        }
        groupRecycler.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(requireContext())
        groupRecycler.adapter = groupAdapter
        val btnGroup = view.findViewById<ImageButton>(R.id.btn_group)
        btnGroup.visibility = if (viewModel.isPhotosTab) View.VISIBLE else View.GONE
        fun applyGroupMode() {
            val grouped = viewModel.isPhotosTab && viewModel.groupMode.value != 0 && viewModel.query.value.isBlank()
            recycler.visibility = if (grouped) View.GONE else View.VISIBLE
            groupRecycler.visibility = if (grouped) View.VISIBLE else View.GONE
            view.findViewById<View>(R.id.btn_sort).visibility = if (grouped) View.GONE else View.VISIBLE
            view.findViewById<View>(R.id.btn_view).visibility = if (grouped) View.GONE else View.VISIBLE
            if (grouped) viewModel.loadGroups()
        }
        btnGroup.setOnClickListener {
            val labels = arrayOf(getString(R.string.group_all), getString(R.string.group_month), getString(R.string.group_year))
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.action_group)
                .setSingleChoiceItems(labels, viewModel.groupMode.value) { dialog, which ->
                    viewModel.groupMode.value = which
                    dialog.dismiss()
                }
                .show()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.groupMode.collect { applyGroupMode() } }
                launch { viewModel.query.collect { applyGroupMode() } }
                launch { viewModel.groups.collect { groupAdapter.submitList(it) } }
            }
        }
        view.findViewById<ImageButton>(R.id.btn_view).setOnClickListener {
            tileDp = when (tileDp) { 120 -> 90; 90 -> 180; else -> 120 }
            val next = com.temzit.gallery.ui.common.AdaptiveGrid.columns(recycler.width / resources.displayMetrics.density, tileDp)
            grid.spanCount = next
            adapter.spanCount = next
            adapter.notifyDataSetChanged()
        }

        grantBtn.setOnClickListener {
            if (PermissionHelper.hasPermission(requireContext())) adapter.refresh()
            else permissionLauncher.launch(PermissionHelper.requiredPermissions())
        }

        view.findViewById<ImageButton>(R.id.btn_close_selection).setOnClickListener {
            viewModel.clearSelection()
        }
        view.findViewById<ImageButton>(R.id.btn_share).setOnClickListener {
            ShareHelper.share(requireContext(), viewModel.selection.value.map { it.uri })
            viewModel.clearSelection()
        }
        view.findViewById<ImageButton>(R.id.btn_delete).setOnClickListener {
            val count = viewModel.selection.value.size
            if (count == 0) return@setOnClickListener
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.trash_confirm_title else R.string.delete_confirm_title)
                .setMessage(getString(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.trash_confirm_message else R.string.delete_confirm_message, count))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ -> requestDelete() }
                .show()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.pager.collectLatest { adapter.submitData(it) }
                }
                launch {
                    viewModel.selection.collectLatest { sel ->
                        adapter.applySelection(sel)
                        adapter.selecting = sel.isNotEmpty()
                        selectionBar.visibility = if (sel.isEmpty()) View.GONE else View.VISIBLE
                        selectionCount.text = getString(R.string.selected_count, sel.size)
                    }
                }
                launch {
                    viewModel.changes.collectLatest { adapter.refresh() }
                }
                launch {
                    adapter.loadStateFlow.collectLatest { states ->
                        val empty = states.refresh is LoadState.NotLoading && adapter.itemCount == 0
                        refreshGate(empty, (states.refresh as? LoadState.Error)?.error)
                    }
                }
            }
        }
    }

    fun hasSelection(): Boolean = viewModel.selection.value.isNotEmpty()

    fun cancelSelection() {
        viewModel.clearSelection()
    }

    private fun requestDelete() {
        viewLifecycleOwner.lifecycleScope.launch {
            pendingDeleteIds = viewModel.selectedIds()
            when (val outcome = viewModel.deleteSelected()) {
                is MediaStoreSource.DeleteOutcome.NeedsApproval ->
                    deleteLauncher.launch(IntentSenderRequest.Builder(outcome.sender).build())
                is MediaStoreSource.DeleteOutcome.Deleted -> {
                    viewModel.markDeleted(pendingDeleteIds)
                    pendingDeleteIds = emptyList()
                    requireContext().toast(getString(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.moved_to_trash else R.string.deleted))
                    viewModel.clearSelection()
                }
                MediaStoreSource.DeleteOutcome.Failed -> {
                    pendingDeleteIds = emptyList()
                    requireContext().toast(getString(R.string.delete_failed))
                    viewModel.clearSelection()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::adapter.isInitialized) adapter.refresh()
        if (viewModel.groupMode.value != 0) viewModel.loadGroups()
    }

    private fun refreshGate(listEmpty: Boolean = false, error: Throwable? = null) {
        val v = view ?: return
        val emptyView = v.findViewById<View>(R.id.empty_view)
        val text = v.findViewById<TextView>(R.id.empty_text)
        val button = v.findViewById<MaterialButton>(R.id.btn_grant)
        val granted = PermissionHelper.hasPermission(requireContext())
        emptyView.visibility = if (!granted || listEmpty || error != null) View.VISIBLE else View.GONE
        text.text = when {
            !granted -> getString(R.string.permission_needed)
            error != null -> getString(R.string.load_error) + "\n" + error.javaClass.simpleName + ": " + error.localizedMessage
            viewModel.favoritesOnly -> getString(R.string.empty_favorites)
            viewModel.videosOnly -> getString(R.string.empty_videos)
            else -> getString(R.string.empty_photos)
        }
        button.visibility = View.VISIBLE
        button.setText(if (granted) R.string.retry else R.string.grant_permission)
    }

    override fun toggleSearchUi() {
        val pill = view?.findViewById<View>(R.id.search_pill) ?: return
        SearchPill.toggle(pill) { visible ->
            (activity as? SearchBarHost)?.setNavBarVisible(!visible)
        }
    }

    override fun isSearchOpen(): Boolean =
        view?.findViewById<View>(R.id.search_pill)?.visibility == View.VISIBLE

    companion object {
        const val MODE_GALLERY = 0
        const val MODE_VIDEOS = 1
        const val MODE_FAVORITES = 2

        fun newInstance(mode: Int) = PhotosFragment().apply {
            arguments = bundleOf("mode" to mode)
        }
    }
}
