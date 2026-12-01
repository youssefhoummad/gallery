package com.temzit.gallery.ui.folders

import android.app.Activity
import android.content.IntentSender
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.temzit.gallery.R
import com.temzit.gallery.data.media.MediaItem
import com.temzit.gallery.data.media.MediaStoreSource
import com.temzit.gallery.data.media.MediaType
import com.temzit.gallery.util.ThumbnailLoader
import com.temzit.gallery.util.applyBottomInset
import com.temzit.gallery.util.applyTopInset
import com.temzit.gallery.util.toast
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/** Recycle bin: lists MediaStore-trashed items, restore or delete forever. */
@AndroidEntryPoint
class TrashActivity : AppCompatActivity() {

    @Inject lateinit var store: MediaStoreSource

    private var items: List<MediaItem> = emptyList()
    private val selected = LinkedHashSet<Long>()
    private lateinit var adapter: TrashAdapter
    private lateinit var actions: View
    private lateinit var empty: View
    private lateinit var title: TextView
    private var pendingToast: Int = 0
    private var dragSelecting = false

    private val approvalLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && pendingToast != 0) toast(getString(pendingToast))
        pendingToast = 0
        selected.clear()
        reload()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trash)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        findViewById<View>(R.id.trash_toolbar_row).applyTopInset()
        actions = findViewById(R.id.trash_actions)
        actions.applyBottomInset()
        empty = findViewById(R.id.empty_view)
        title = findViewById(R.id.trash_title)
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (selected.isNotEmpty()) {
                    selected.clear(); adapter.submit(items, selected); updateBar()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        adapter = TrashAdapter(
            onTap = { item ->
                if (!selected.remove(item.id)) selected.add(item.id)
                adapter.notifyDataSetChanged()
                updateBar()
            },
            onLong = { item ->
                dragSelecting = true
                if (selected.add(item.id)) { adapter.notifyDataSetChanged(); updateBar() }
            }
        )
        val recycler = findViewById<RecyclerView>(R.id.recycler)
        val grid = GridLayoutManager(this, 3)
        recycler.layoutManager = grid
        com.temzit.gallery.ui.common.AdaptiveGrid.bind(recycler, grid)
        recycler.adapter = adapter
        recycler.addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: android.view.MotionEvent): Boolean {
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_MOVE -> if (dragSelecting) {
                        val child = rv.findChildViewUnder(e.x, e.y)
                        val pos = child?.let { rv.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION
                        val item = items.getOrNull(pos)
                        if (item != null && selected.add(item.id)) {
                            adapter.notifyDataSetChanged(); updateBar()
                        }
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> dragSelecting = false
                }
                return dragSelecting && e.actionMasked == android.view.MotionEvent.ACTION_MOVE
            }
            override fun onTouchEvent(rv: RecyclerView, e: android.view.MotionEvent) {
                if (e.actionMasked == android.view.MotionEvent.ACTION_UP ||
                    e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) dragSelecting = false
                if (e.actionMasked == android.view.MotionEvent.ACTION_MOVE && dragSelecting) {
                    val child = rv.findChildViewUnder(e.x, e.y)
                    val pos = child?.let { rv.getChildAdapterPosition(it) } ?: RecyclerView.NO_POSITION
                    val item = items.getOrNull(pos)
                    if (item != null && selected.add(item.id)) { adapter.notifyDataSetChanged(); updateBar() }
                }
            }
            override fun onRequestDisallowInterceptTouchEvent(disallow: Boolean) {}
        })

        findViewById<MaterialButton>(R.id.btn_restore).setOnClickListener {
            send(store.restoreRequest(selectedUris()), R.string.restored)
        }
        findViewById<MaterialButton>(R.id.btn_delete_forever).setOnClickListener {
            if (selected.isEmpty()) return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete_forever)
                .setMessage(getString(R.string.delete_confirm_message, selected.size))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete_forever) { _, _ ->
                    send(store.deleteForeverRequest(selectedUris()), R.string.deleted_forever)
                }
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun selectedUris() = items.filter { it.id in selected }.map { it.uri }

    private fun send(sender: IntentSender?, toastRes: Int) {
        if (sender == null) { toast(getString(R.string.delete_failed)); return }
        pendingToast = toastRes
        approvalLauncher.launch(IntentSenderRequest.Builder(sender).build())
    }

    private fun reload() {
        lifecycleScope.launch {
            items = store.queryTrashed()
            selected.retainAll(items.map { it.id }.toSet())
            adapter.submit(items, selected)
            empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            updateBar()
        }
    }

    private fun updateBar() {
        actions.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        title.text = if (selected.isEmpty()) getString(R.string.trash_title)
        else getString(R.string.trash_selected, selected.size)
    }

    private class TrashAdapter(
        private val onTap: (MediaItem) -> Unit,
        private val onLong: (MediaItem) -> Unit
    ) :
        RecyclerView.Adapter<TrashAdapter.VH>() {
        private var data: List<MediaItem> = emptyList()
        private var sel: Set<Long> = emptySet()

        fun submit(list: List<MediaItem>, selection: Set<Long>) {
            data = list; sel = selection; notifyDataSetChanged()
        }

        class VH(val root: FrameLayout, val image: ImageView, val check: ImageView, val days: TextView) :
            RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val size = parent.width / ((parent as RecyclerView).layoutManager as GridLayoutManager).spanCount
            val ctx = parent.context
            val root = FrameLayout(ctx).apply { layoutParams = ViewGroup.LayoutParams(size, size) }
            val img = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(size - 2, size - 2, Gravity.CENTER)
            }
            val d = (24 * ctx.resources.displayMetrics.density).toInt()
            val chk = ImageView(ctx).apply {
                setImageResource(R.drawable.ic_check_circle)
                layoutParams = FrameLayout.LayoutParams(d, d, Gravity.TOP or Gravity.START).apply {
                    setMargins(d / 3, d / 3, 0, 0)
                }
            }
            val dp = ctx.resources.displayMetrics.density
            val badge = TextView(ctx).apply {
                setTextColor(0xFFFFFFFF.toInt()); textSize = 11f
                setBackgroundColor(0x99000000.toInt())
                setPadding((6 * dp).toInt(), (2 * dp).toInt(), (6 * dp).toInt(), (2 * dp).toInt())
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                ).apply { setMargins(0, 0, (4 * dp).toInt(), (4 * dp).toInt()) }
            }
            root.addView(img); root.addView(chk); root.addView(badge)
            return VH(root, img, chk, badge)
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val item = data[position]
            val parent = h.root.parent as? RecyclerView
            val columns = (parent?.layoutManager as? GridLayoutManager)?.spanCount ?: 3
            val side = (parent?.width ?: h.root.width) / columns
            if (side > 0 && h.root.layoutParams.width != side) {
                h.root.layoutParams = h.root.layoutParams.apply { width = side; height = side }
                h.image.layoutParams = h.image.layoutParams.apply { width = side - 2; height = side - 2 }
            }
            ThumbnailLoader.load(h.image, item.uri)
            val on = item.id in sel
            h.check.visibility = if (on) View.VISIBLE else View.GONE
            h.image.alpha = if (on) 0.55f else 1f
            h.root.setOnClickListener { onTap(item) }
            h.root.setOnLongClickListener { onLong(item); true }
            if (item.expiresAtMs > 0L) {
                val left = Math.max(0L, (item.expiresAtMs - System.currentTimeMillis() + 86_399_999L) / 86_400_000L)
                h.days.text = h.root.context.getString(R.string.trash_days_left, left.toInt())
                h.days.visibility = View.VISIBLE
            } else h.days.visibility = View.GONE
        }

        override fun getItemCount() = data.size
    }
}
