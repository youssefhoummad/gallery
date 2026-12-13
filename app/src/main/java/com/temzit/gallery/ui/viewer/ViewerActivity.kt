package com.temzit.gallery.ui.viewer

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.viewModels
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.temzit.gallery.R
import com.temzit.gallery.data.media.MediaFilter
import com.temzit.gallery.data.media.MediaSort
import com.temzit.gallery.data.media.MediaStoreSource
import com.temzit.gallery.data.media.MediaType
import com.temzit.gallery.ui.editor.EditorActivity
import com.temzit.gallery.util.applyTopInset
import com.temzit.gallery.util.ShareHelper
import com.temzit.gallery.util.formatDateOnly
import com.temzit.gallery.util.formatDateTime
import com.temzit.gallery.util.formatTimeOnly
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.temzit.gallery.util.formatDuration
import com.temzit.gallery.util.formatSize
import com.temzit.gallery.util.toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import java.util.Calendar
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ViewerActivity : AppCompatActivity() {

    private val viewModel: ViewerViewModel by viewModels()
    private lateinit var adapter: ViewerPagerAdapter
    private lateinit var pager: ViewPager2
    private var currentScale = 1f
    private var current = 0
    private var positioned = false

    private enum class ViewerGesture { NONE, HORIZONTAL, VERTICAL_DISMISS, SHEET_DRAG, CONSUMED }

    private var gesture = ViewerGesture.NONE
    private var gestureDownX = 0f
    private var gestureDownY = 0f
    private var gestureDownInSheet = false
    private var sheetDragOpening = false
    private var dragTracker: android.view.VelocityTracker? = null
    private val touchSlop by lazy { android.view.ViewConfiguration.get(this).scaledTouchSlop }
    private var sheetEditMode = false

    private val deleteLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) removeCurrent()
    }

    private data class PendingFav(val item: com.temzit.gallery.data.media.MediaItem, val favorite: Boolean)

    private var pendingFav: PendingFav? = null

    private val favLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val pending = pendingFav
        pendingFav = null
        if (result.resultCode == Activity.RESULT_OK && pending != null) {
            lifecycleScope.launch {
                if (viewModel.performSetFavorite(pending.item, pending.favorite)) onFavChanged(pending)
                else toast(getString(R.string.save_failed))
            }
        }
    }

    private data class PendingEdit(val item: com.temzit.gallery.data.media.MediaItem, val name: String?, val date: Long?)

    private var pendingEdit: PendingEdit? = null
    private var sheetDate = 0L

    private val editLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val pending = pendingEdit
        pendingEdit = null
        if (result.resultCode == Activity.RESULT_OK && pending != null) {
            lifecycleScope.launch {
                if (viewModel.performEdit(pending.item, pending.name, pending.date)) {
                    onEdited(pending)
                } else toast(getString(R.string.save_failed))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        pager = findViewById(R.id.pager)
        val topBar = findViewById<View>(R.id.top_bar)
        val infoPanel = findViewById<View>(R.id.info_panel)
        topBar.applyTopInset()
        val panelBasePad = infoPanel.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(infoPanel) { v, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val sys = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // Keep the sheet (and the name field) above the keyboard.
            v.updatePadding(bottom = panelBasePad + maxOf(ime.bottom, sys.bottom))
            insets
        }
        val titleDate = findViewById<TextView>(R.id.title_date)

        adapter = ViewerPagerAdapter(
            scope = lifecycleScope,
            idsProvider = { viewModel.state.value?.ids ?: emptyList() },
            peek = { viewModel.peek(it) },
            load = { viewModel.itemAt(it) },
            onPhotoTap = { toggleBars() },
            onScaleChange = { currentScale = it },
            isCurrent = { it == current }
        )
        pager.adapter = adapter
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                current = position
                currentScale = 1f
                adapter.pauseAll()
                adapter.play(position)
                closeInfoSheet(animate = false)
                updateTitle()
            }
        })


        // "Open with" / shares from other apps arrive as ACTION_VIEW (data)
        // or ACTION_SEND (EXTRA_STREAM); library browsing uses extras.
        val externalUri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                if (android.os.Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (externalUri != null) {
            viewModel.initExternalUri(externalUri, intent.type)
        } else {
            viewModel.init(
                intent.getLongArrayExtra(EXTRA_BUCKET_IDS)?.toList(),
                intent.getLongExtra(EXTRA_START_ID, -1L),
                intent.getStringExtra(EXTRA_QUERY)?.takeIf { it.isNotBlank() },
                MediaSort.entries.getOrElse(intent.getIntExtra(EXTRA_SORT, 0)) { MediaSort.DATE_DESC },
                intent.getBooleanExtra(EXTRA_FAVORITES, false),
                MediaFilter.entries.getOrElse(intent.getIntExtra(EXTRA_FILTER, 0)) { MediaFilter.ALL },
                intent.getBooleanExtra(EXTRA_EXCLUDE, false)
            )
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collectLatest { state ->
                    if (state == null) return@collectLatest
                    if (state.ids.isEmpty()) { finish(); return@collectLatest }
                    adapter.notifyDataSetChanged()
                    if (!positioned) {
                        positioned = true
                        pager.setCurrentItem(state.startIndex, false)
                        current = state.startIndex
                        updateTitle()
                    }
                }
            }
        }

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.btn_share).setOnClickListener {
            currentItem()?.let { ShareHelper.share(this, listOf(it.uri)) }
        }
        findViewById<ImageButton>(R.id.btn_more).setOnClickListener { anchor ->
            val item = currentItem()
            val entries = mutableListOf<com.temzit.gallery.ui.common.IconMenu.Entry>()
            if (item != null && item.id >= 0) {
                entries += com.temzit.gallery.ui.common.IconMenu.Entry(
                    MENU_FAV,
                    if (item.isFavorite) R.drawable.mn_heart_slash else R.drawable.mn_heart,
                    getString(if (item.isFavorite) R.string.unfavorite else R.string.favorite)
                )
            }
            if (item?.type == MediaType.IMAGE) {
                entries += com.temzit.gallery.ui.common.IconMenu.Entry(MENU_EDIT, R.drawable.mn_edit, getString(R.string.edit))
            }
            entries += com.temzit.gallery.ui.common.IconMenu.Entry(MENU_INFO, R.drawable.mn_info, getString(R.string.info))
            entries += com.temzit.gallery.ui.common.IconMenu.Entry(MENU_WALLPAPER, R.drawable.mn_wallpaper, getString(R.string.set_wallpaper))
            com.temzit.gallery.ui.common.IconMenu.show(anchor, entries) { id ->
                when (id) {
                    MENU_FAV -> currentItem()?.let { cur -> toggleFavorite(cur) }
                    MENU_EDIT -> currentItem()?.let { cur ->
                        startActivity(Intent(this, EditorActivity::class.java).apply {
                            putExtra(EditorActivity.EXTRA_URI, cur.uri)
                        })
                    }
                    MENU_INFO -> if (infoPanel.visibility == View.VISIBLE) closeInfoSheet() else openInfoSheet()
                    MENU_WALLPAPER -> setWallpaper()
                }
            }
        }
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_save_info)
            .setOnClickListener { saveInfo() }
        // The line is two tap targets: the date part opens the date dialog, the time part
        // opens the time dialog. Both are saved together by the same حفظ button.
        findViewById<TextView>(R.id.edit_date).setOnClickListener {
            if (!sheetEditMode) setSheetEditMode(true)
            pickSheetDate()
        }
        findViewById<TextView>(R.id.edit_time).setOnClickListener {
            if (!sheetEditMode) setSheetEditMode(true)
            pickSheetTime()
        }
        findViewById<View>(R.id.sheet_scrim).setOnClickListener { closeInfoSheet() }
        findViewById<ImageButton>(R.id.btn_edit_info).setOnClickListener {
            setSheetEditMode(!sheetEditMode)
        }
        setupSheetDrag()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (findViewById<View>(R.id.info_panel).visibility == View.VISIBLE) {
                    closeInfoSheet()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
        findViewById<ImageButton>(R.id.btn_delete).setOnClickListener {
            val item = currentItem() ?: return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setTitle(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.trash_confirm_title else R.string.delete_confirm_title)
                .setMessage(getString(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.trash_confirm_message else R.string.delete_confirm_message, 1))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ -> deleteCurrent(item) }
                .show()
        }
        updateTitle()
    }

    private fun currentItem() = viewModel.peek(current)

    private fun toggleFavorite(item: com.temzit.gallery.data.media.MediaItem) {
        val target = !item.isFavorite
        lifecycleScope.launch {
            when (val outcome = viewModel.setFavorite(item, target)) {
                is MediaStoreSource.EditOutcome.NeedsApproval -> {
                    pendingFav = PendingFav(item, target)
                    favLauncher.launch(
                        androidx.activity.result.IntentSenderRequest.Builder(outcome.sender).build()
                    )
                }
                MediaStoreSource.EditOutcome.Done -> onFavChanged(PendingFav(item, target))
                MediaStoreSource.EditOutcome.Failed -> toast(getString(R.string.save_failed))
            }
        }
    }

    private fun onFavChanged(pending: PendingFav) {
        viewModel.patchFavorite(current, pending.favorite)
        viewModel.notifyChanged()
    }

    private fun setWallpaper() {
        val item = currentItem() ?: return
        try {
            // The dedicated wallpaper cropper; throws when the device has none (MIUI).
            val intent = android.app.WallpaperManager.getInstance(this)
                .getCropAndSetWallpaperIntent(item.uri)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(intent)
            return
        } catch (_: Exception) {
            // No system cropper on this device: set the wallpaper from here instead.
        }
        if (item.type == MediaType.VIDEO) {
            toast(getString(R.string.wallpaper_failed))
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.set_wallpaper)
            .setItems(arrayOf(
                getString(R.string.wallpaper_home),
                getString(R.string.wallpaper_lock),
                getString(R.string.wallpaper_both)
            )) { _, which ->
                val flags = when (which) {
                    0 -> android.app.WallpaperManager.FLAG_SYSTEM
                    1 -> android.app.WallpaperManager.FLAG_LOCK
                    else -> android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK
                }
                applyWallpaper(item, flags)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Sets the wallpaper ourselves; needs only the SET_WALLPAPER permission. */
    private fun applyWallpaper(item: com.temzit.gallery.data.media.MediaItem, flags: Int) {
        lifecycleScope.launch {
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                var bmp: android.graphics.Bitmap? = null
                try {
                    val decoded = decodeWallpaper(item.uri, 2560) ?: return@withContext false
                    bmp = decoded
                    val wm = android.app.WallpaperManager.getInstance(this@ViewerActivity)
                    wm.setBitmap(decoded, null, true, flags)
                    true
                } catch (e: Exception) {
                    android.util.Log.w("Wallpaper", "setBitmap failed", e)
                    false
                } finally {
                    try { bmp?.recycle() } catch (_: Exception) { }
                }
            }
            toast(getString(if (ok) R.string.wallpaper_set else R.string.wallpaper_failed))
        }
    }

    /** Decodes downscaled and upright, so a 12 MP photo cannot exhaust the heap. */
    private fun decodeWallpaper(uri: android.net.Uri, maxDim: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        val deg = try {
            val exif = contentResolver.openInputStream(uri)?.use { androidx.exifinterface.media.ExifInterface(it) }
            when (exif?.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) { 0 }
        if (deg == 0) return raw
        val m = android.graphics.Matrix().apply { postRotate(deg.toFloat()) }
        val out = android.graphics.Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (out !== raw) raw.recycle()
        return out
    }

    private fun updateTitle() {
        val titleDate = findViewById<TextView>(R.id.title_date)
        val item = currentItem()
        if (item != null) {
            titleDate.text = formatDateTime(item.dateTaken)
        } else {
            val ids = viewModel.state.value?.ids
            titleDate.text = if (ids != null && current in ids.indices)
                formatDateTime(ids[current].dateTaken) else ""
        }
        lifecycleScope.launch {
            if (item == null && viewModel.state.value != null) {
                viewModel.itemAt(current)
                if (!isFinishing) {
                    val now = currentItem()
                    val titleD = findViewById<TextView>(R.id.title_date)
                    now?.let { titleD.text = formatDateTime(it.dateTaken) }
                }
            }
        }
    }

    private fun deleteCurrent(item: com.temzit.gallery.data.media.MediaItem) {
        lifecycleScope.launch {
            when (val outcome = viewModel.delete(item)) {
                is MediaStoreSource.DeleteOutcome.NeedsApproval ->
                    deleteLauncher.launch(
                        androidx.activity.result.IntentSenderRequest.Builder(outcome.sender).build()
                    )
                is MediaStoreSource.DeleteOutcome.Deleted -> {
                    toast(getString(if (android.os.Build.VERSION.SDK_INT >= 30) R.string.moved_to_trash else R.string.deleted))
                    removeCurrent()
                }
                MediaStoreSource.DeleteOutcome.Failed -> toast(getString(R.string.delete_failed))
            }
        }
    }

    private fun removeCurrent() {
        viewModel.removeAt(current)
        adapter.notifyItemRemoved(current)
        if (viewModel.state.value?.ids.isNullOrEmpty()) finish() else updateTitle()
    }

    private fun openInfoSheet() {
        val item = currentItem() ?: return
        fillSheet(item)
        val panel = findViewById<View>(R.id.info_panel)
        panel.layoutParams = panel.layoutParams.apply {
            height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        }
        setSheetEditMode(false)
        findViewById<View>(R.id.sheet_scrim).visibility = View.VISIBLE
        panel.visibility = View.VISIBLE
        panel.post {
            panel.translationY = panel.height.toFloat()
            panel.animate().translationY(0f).setDuration(220).start()
        }
    }

    private fun closeInfoSheet(animate: Boolean = true) {
        val panel = findViewById<View>(R.id.info_panel)
        if (panel.visibility != View.VISIBLE) return
        if (animate) {
            panel.animate().translationY(panel.height.toFloat()).setDuration(160)
                .withEndAction {
                    panel.visibility = View.GONE
                    panel.translationY = 0f
                }.start()
        } else {
            panel.animate().cancel()
            panel.visibility = View.GONE
            panel.translationY = 0f
        }
        findViewById<View>(R.id.sheet_scrim).visibility = View.GONE
    }

    private fun setSheetEditMode(enabled: Boolean) {
        sheetEditMode = enabled
        val name = findViewById<EditText>(R.id.edit_name)
        name.isEnabled = enabled
        findViewById<View>(R.id.btn_save_info).visibility =
            if (enabled) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.edit_date).isClickable = enabled
        findViewById<TextView>(R.id.edit_time).isClickable = enabled
        updatePeopleBadges()
        // The pencil only enables editing; the keyboard opens when the user
        // taps the name field itself.
        val imm = getSystemService(INPUT_METHOD_SERVICE)
            as android.view.inputmethod.InputMethodManager
        if (!enabled) {
            imm.hideSoftInputFromWindow(name.windowToken, 0)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSheetDrag() {
        val panel = findViewById<View>(R.id.info_panel)
        var downY = 0f
        var dragging = false
        var tracker: android.view.VelocityTracker? = null
        panel.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY
                    dragging = false
                    tracker?.recycle()
                    tracker = android.view.VelocityTracker.obtain()
                    tracker?.addMovement(e)
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(e)
                    val dy = e.rawY - downY
                    if (!dragging && dy > touchSlop) dragging = true
                    if (dragging) v.translationY = dy.coerceAtLeast(0f)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    val dy = (e.rawY - downY).coerceAtLeast(0f)
                    tracker?.computeCurrentVelocity(1000)
                    val vy = tracker?.yVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    if (dy > v.height * 0.25f || vy > FLING_VELOCITY) closeInfoSheet()
                    else v.animate().translationY(0f).setDuration(140).start()
                    dragging = false
                }
            }
            false
        }
    }

    private fun fillSheet(item: com.temzit.gallery.data.media.MediaItem) {
        sheetDate = item.dateTaken
        findViewById<EditText>(R.id.edit_name).setText(item.displayName ?: "")
        showSheetDateTime()
        findViewById<TextView>(R.id.info_size).text = formatSize(item.size)
        findViewById<TextView>(R.id.info_dimensions).text =
            if (item.width > 0) "${item.width} × ${item.height}" else getString(R.string.unknown)
        val durationRow = findViewById<View>(R.id.info_duration_row)
        if (item.type == MediaType.VIDEO && item.durationMs > 0) {
            durationRow.visibility = View.VISIBLE
            findViewById<TextView>(R.id.info_duration).text = formatDuration(item.durationMs)
        } else {
            durationRow.visibility = View.GONE
        }
        fillPeople(item)
        val pathView = findViewById<TextView>(R.id.info_path)
        pathView.text = item.bucketName ?: "…"
        lifecycleScope.launch {
            val full = viewModel.pathFor(item)
            val folder = full?.substringBeforeLast('/')
                ?.removePrefix("/storage/emulated/0/")
                ?.ifBlank { null }
            pathView.text = folder ?: item.bucketName ?: getString(R.string.unknown)
        }
    }

    /** The per-person remove buttons show only while the sheet is in edit mode (pencil). */
    private fun updatePeopleBadges() {
        val row = findViewById<android.widget.LinearLayout>(R.id.info_people_row) ?: return
        for (i in 0 until row.childCount) {
            val frame = (row.getChildAt(i) as? android.view.ViewGroup)?.getChildAt(0) as? android.view.ViewGroup ?: continue
            frame.findViewWithTag<View>("face_remove")?.visibility = if (sheetEditMode) View.VISIBLE else View.GONE
        }
    }

    /** People found in this photo, each with a remove button in case the model got it wrong. */
    private fun fillPeople(item: com.temzit.gallery.data.media.MediaItem) {
        val box = findViewById<View>(R.id.info_people_box)
        val row = findViewById<android.widget.LinearLayout>(R.id.info_people_row)
        box.visibility = View.GONE
        if (!com.temzit.gallery.faces.FaceFeature.ENABLED || item.type != MediaType.IMAGE) return
        lifecycleScope.launch {
            val faces = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try { com.temzit.gallery.faces.FaceScanner.store(applicationContext).facesOfMedia(item.id) } catch (_: Throwable) { emptyList() }
            }
            if (currentItem()?.id != item.id) return@launch
            row.removeAllViews()
            if (faces.isEmpty()) return@launch
            val dp = resources.displayMetrics.density
            for (fr in faces) {
                val cell = android.widget.LinearLayout(this@ViewerActivity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER_HORIZONTAL
                    setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
                }
                val frame = android.widget.FrameLayout(this@ViewerActivity)
                val face = android.widget.ImageView(this@ViewerActivity).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } }
                    clipToOutline = true
                    setImageBitmap(android.graphics.BitmapFactory.decodeByteArray(fr.thumb, 0, fr.thumb.size))
                }
                frame.addView(face, android.widget.FrameLayout.LayoutParams((60 * dp).toInt(), (60 * dp).toInt()))
                val del = ImageButton(this@ViewerActivity).apply {
                    setImageResource(R.drawable.ic_delete)
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xCC000000.toInt()) }
                    imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
                    setPadding((4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
                    contentDescription = getString(R.string.people_remove)
                    tag = "face_remove"
                    visibility = if (sheetEditMode) View.VISIBLE else View.GONE
                    setOnClickListener {
                        com.google.android.material.dialog.MaterialAlertDialogBuilder(this@ViewerActivity)
                            .setMessage(R.string.people_remove_face)
                            .setPositiveButton(R.string.people_not_this_person) { _, _ ->
                                lifecycleScope.launch {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.temzit.gallery.faces.FaceScanner.store(applicationContext).detachFace(fr.id) }
                                    currentItem()?.let { fillPeople(it) }
                                }
                            }
                            .setNeutralButton(R.string.people_delete_thumb) { _, _ ->
                                lifecycleScope.launch {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.temzit.gallery.faces.FaceScanner.store(applicationContext).deleteFace(fr.id) }
                                    currentItem()?.let { fillPeople(it) }
                                }
                            }
                            .setNegativeButton(R.string.cancel, null).show()
                    }
                }
                frame.addView(del, android.widget.FrameLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt(), android.view.Gravity.TOP or android.view.Gravity.END))
                cell.setOnClickListener {
                    if (!sheetEditMode) startActivity(android.content.Intent(this@ViewerActivity, com.temzit.gallery.faces.ui.PersonActivity::class.java)
                        .putExtra(com.temzit.gallery.faces.ui.PersonActivity.EXTRA_ID, fr.personId))
                }
                cell.addView(frame, android.widget.LinearLayout.LayoutParams((60 * dp).toInt(), (60 * dp).toInt()))
                cell.addView(TextView(this@ViewerActivity).apply {
                    text = fr.name ?: getString(R.string.people_unnamed); textSize = 12f; maxLines = 1; gravity = android.view.Gravity.CENTER
                    ellipsize = android.text.TextUtils.TruncateAt.END; alpha = if (fr.name == null) 0.6f else 1f
                    maxWidth = (84 * dp).toInt(); setPadding((2 * dp).toInt(), 0, (2 * dp).toInt(), (2 * dp).toInt())
                    setTextColor(com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
                }, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (4 * dp).toInt() })
                row.addView(cell)
            }
            box.visibility = View.VISIBLE
        }
    }

    private fun pickSheetDate() {
        if (!sheetEditMode) return
        currentItem() ?: return
        val cal = Calendar.getInstance().apply { timeInMillis = sheetDate }
        val latin = java.util.Locale.Builder().setLocale(resources.configuration.locales[0])
            .setUnicodeLocaleKeyword("nu", "latn").build()
        val pickerCtx = android.view.ContextThemeWrapper(this, R.style.Theme_Almaared).also {
            it.applyOverrideConfiguration(android.content.res.Configuration(resources.configuration).apply { setLocale(latin) })
        }
        // The framework picker reads the default locale too: use Western digits (0-9) for both.
        val prevDefault = java.util.Locale.getDefault()
        java.util.Locale.setDefault(latin)
        try { DatePickerDialog(
            pickerCtx,
            { _, year, month, day ->
                cal.set(year, month, day)
                sheetDate = cal.timeInMillis
                showSheetDateTime()
            },
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)
        ).show() } finally { java.util.Locale.setDefault(prevDefault) }
    }

    /** The time half of the line: its own dialog, the date is left alone. */
    private fun pickSheetTime() {
        if (!sheetEditMode) return
        currentItem() ?: return
        val cal = Calendar.getInstance().apply { timeInMillis = sheetDate }
        val latin = java.util.Locale.Builder().setLocale(resources.configuration.locales[0])
            .setUnicodeLocaleKeyword("nu", "latn").build()
        val pickerCtx = android.view.ContextThemeWrapper(this, R.style.Theme_Almaared).also {
            it.applyOverrideConfiguration(android.content.res.Configuration(resources.configuration).apply { setLocale(latin) })
        }
        val prevDefault = java.util.Locale.getDefault()
        java.util.Locale.setDefault(latin)
        try { android.app.TimePickerDialog(
            pickerCtx,
            { _, hour, minute ->
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, minute)
                sheetDate = cal.timeInMillis
                showSheetDateTime()
            },
            cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), false
        ).show() } finally { java.util.Locale.setDefault(prevDefault) }
    }

    private fun showSheetDateTime() {
        findViewById<TextView>(R.id.edit_date).text = formatDateOnly(sheetDate)
        findViewById<TextView>(R.id.edit_time).text = formatTimeOnly(sheetDate)
    }

    private fun saveInfo() {
        val item = currentItem() ?: return
        val origName = item.displayName.orEmpty()
        val ext = origName.substringAfterLast('.', "")
        var newName = findViewById<EditText>(R.id.edit_name).text.toString().trim()
            .ifEmpty { null }
        if (newName != null && ext.isNotEmpty() && !newName.endsWith(".$ext", ignoreCase = true)) {
            newName = "$newName.$ext"
        }
        if (newName != null && (newName.contains('/') || newName.contains('\\'))) {
            toast(getString(R.string.save_failed))
            return
        }
        val nameChanged = newName != null && newName != origName
        val newDate = if (sheetDate != item.dateTaken) sheetDate else null
        if (newDate != null && item.type == MediaType.VIDEO) {
            toast(getString(R.string.time_video_unsupported))
            return
        }
        if (!nameChanged && newDate == null) {
            closeInfoSheet()
            return
        }
        val finalName = if (nameChanged) newName else null
        lifecycleScope.launch {
            when (val outcome = viewModel.editMedia(item, finalName, newDate)) {
                is MediaStoreSource.EditOutcome.NeedsApproval -> {
                    pendingEdit = PendingEdit(item, finalName, newDate)
                    editLauncher.launch(
                        androidx.activity.result.IntentSenderRequest.Builder(outcome.sender).build()
                    )
                }
                MediaStoreSource.EditOutcome.Done ->
                    onEdited(PendingEdit(item, finalName, newDate))
                MediaStoreSource.EditOutcome.Failed -> toast(getString(R.string.save_failed))
            }
        }
    }

    private fun onEdited(edit: PendingEdit) {
        viewModel.patchCache(current, edit.name, edit.date)
        updateTitle()
        currentItem()?.let { fillSheet(it) }
        toast(getString(R.string.edit_saved))
    }

    private fun toggleBars() {
        val top = findViewById<View>(R.id.top_bar)
        val show = top.visibility != View.VISIBLE
        top.visibility = if (show) View.VISIBLE else View.GONE
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (show) controller.show(WindowInsetsCompat.Type.systemBars())
        else controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /**
     * Slop-based directional routing (vertical vs horizontal decided after a
     * small movement) with live drag tracking: the sheet and the photo follow
     * the finger continuously, and the release decision uses distance plus a
     * modest fling velocity. Runs at dispatch level so PhotoView's
     * requestDisallowInterceptTouchEvent cannot swallow vertical drags.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val sheetOpen = findViewById<View>(R.id.info_panel).visibility == View.VISIBLE
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gesture = ViewerGesture.NONE
                gestureDownX = ev.rawX
                gestureDownY = ev.rawY
                gestureDownInSheet = false
                dragTracker?.recycle()
                dragTracker = null
                if (sheetOpen) {
                    val panel = findViewById<View>(R.id.info_panel)
                    val rect = android.graphics.Rect()
                    panel.getGlobalVisibleRect(rect)
                    gestureDownInSheet = rect.contains(ev.rawX.toInt(), ev.rawY.toInt())
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (ev.pointerCount > 1) {
                    when (gesture) {
                        ViewerGesture.VERTICAL_DISMISS -> settleDismiss(snapBack = true)
                        ViewerGesture.SHEET_DRAG -> abortSheetDrag()
                        else -> {}
                    }
                    releaseTracker()
                    gesture = ViewerGesture.NONE
                } else when (gesture) {
                    ViewerGesture.NONE -> {
                        val dy = ev.rawY - gestureDownY
                        val dx = ev.rawX - gestureDownX
                        if (abs(dy) > touchSlop && abs(dy) > abs(dx) && currentScale <= 1.02f) {
                            if (sheetOpen) {
                                if (dy > touchSlop && !gestureDownInSheet) {
                                    beginSheetDrag(opening = false, ev = ev)
                                    return true
                                }
                            } else if (dy < 0) {
                                beginSheetDrag(opening = true, ev = ev)
                                return true
                            } else {
                                gesture = ViewerGesture.VERTICAL_DISMISS
                                cancelChildren(ev)
                                lockPagerHorizontal()
                                startTracker(ev)
                                applyDismissDrag(dy)
                                return true
                            }
                        } else if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                            gesture = ViewerGesture.HORIZONTAL
                        }
                    }
                    ViewerGesture.VERTICAL_DISMISS -> {
                        dragTracker?.addMovement(ev)
                        applyDismissDrag((ev.rawY - gestureDownY).coerceAtLeast(0f))
                        return true
                    }
                    ViewerGesture.SHEET_DRAG -> {
                        dragTracker?.addMovement(ev)
                        val panel = findViewById<View>(R.id.info_panel)
                        val h = measureSheetHeight()
                        val dy = ev.rawY - gestureDownY
                        panel.translationY = if (sheetDragOpening) {
                            (h + dy).coerceIn(0f, h.toFloat())
                        } else {
                            dy.coerceIn(0f, h.toFloat())
                        }
                        return true
                    }
                    else -> {}
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (gesture) {
                    ViewerGesture.VERTICAL_DISMISS -> {
                        val dy = (ev.rawY - gestureDownY).coerceAtLeast(0f)
                        val vy = trackedVelocity()
                        gesture = ViewerGesture.NONE
                        val close = dy > pager.height * DISMISS_DISTANCE || vy > FLING_VELOCITY
                        settleDismiss(snapBack = !close)
                        return true
                    }
                    ViewerGesture.SHEET_DRAG -> {
                        val vy = trackedVelocity()
                        gesture = ViewerGesture.NONE
                        settleSheetDrag(vy)
                        return true
                    }
                    else -> gesture = ViewerGesture.NONE
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private val sheetHalfHeight: Int
        get() = resources.displayMetrics.heightPixels / 2

    private fun measureSheetHeight(): Int {
        val panel = findViewById<View>(R.id.info_panel)
        if (panel.height > 0) return panel.height
        if (panel.measuredHeight > 0) return panel.measuredHeight
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(
                resources.displayMetrics.widthPixels, View.MeasureSpec.EXACTLY
            ),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        return panel.measuredHeight.takeIf { it > 0 } ?: sheetHalfHeight
    }

    private fun lockPagerHorizontal() {
        pager.isUserInputEnabled = false
        (pager.getChildAt(0) as? RecyclerView)?.stopScroll()
        pager.setCurrentItem(pager.currentItem, false)
        pager.translationX = 0f
    }

    private fun cancelChildren(ev: MotionEvent) {
        val cancel = MotionEvent.obtain(ev)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun startTracker(ev: MotionEvent) {
        dragTracker?.recycle()
        dragTracker = android.view.VelocityTracker.obtain()
        dragTracker?.addMovement(ev)
    }

    private fun trackedVelocity(): Float {
        dragTracker?.computeCurrentVelocity(1000)
        val vy = dragTracker?.yVelocity ?: 0f
        releaseTracker()
        return vy
    }

    private fun releaseTracker() {
        dragTracker?.recycle()
        dragTracker = null
    }

    private fun beginSheetDrag(opening: Boolean, ev: MotionEvent) {
        gesture = ViewerGesture.SHEET_DRAG
        sheetDragOpening = opening
        cancelChildren(ev)
        lockPagerHorizontal()
        startTracker(ev)
        if (opening) {
            currentItem()?.let { fillSheet(it) }
            val panel = findViewById<View>(R.id.info_panel)
            panel.layoutParams = panel.layoutParams.apply {
                height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            }
            setSheetEditMode(false)
            findViewById<View>(R.id.sheet_scrim).visibility = View.VISIBLE
            panel.visibility = View.VISIBLE
            panel.translationY = measureSheetHeight().toFloat()
        }
    }

    private fun settleSheetDrag(vy: Float) {
        pager.isUserInputEnabled = true
        val panel = findViewById<View>(R.id.info_panel)
        val h = measureSheetHeight().toFloat()
        if (sheetDragOpening) {
            val revealed = h - panel.translationY
            if (revealed > h * 0.35f || vy < -FLING_VELOCITY) {
                panel.animate().translationY(0f).setDuration(160).start()
            } else {
                panel.animate().translationY(h).setDuration(160).withEndAction {
                    panel.visibility = View.GONE
                    panel.translationY = 0f
                    findViewById<View>(R.id.sheet_scrim).visibility = View.GONE
                }.start()
            }
        } else {
            if (panel.translationY > h * 0.25f || vy > FLING_VELOCITY) closeInfoSheet()
            else panel.animate().translationY(0f).setDuration(160).start()
        }
    }

    private fun abortSheetDrag() {
        pager.isUserInputEnabled = true
        val panel = findViewById<View>(R.id.info_panel)
        if (sheetDragOpening) {
            val h = measureSheetHeight().toFloat()
            panel.animate().translationY(h).setDuration(140).withEndAction {
                panel.visibility = View.GONE
                panel.translationY = 0f
                findViewById<View>(R.id.sheet_scrim).visibility = View.GONE
            }.start()
        } else {
            panel.animate().translationY(0f).setDuration(140).start()
        }
    }

    private fun applyDismissDrag(dy: Float) {
        pager.translationY = dy
        pager.translationX = 0f
        pager.alpha = 1f - (dy / (pager.height * 1.4f)).coerceIn(0f, 0.7f)
        setChromeAlpha(1f - (dy / (pager.height * 0.85f)).coerceIn(0f, 1f))
    }

    private fun setChromeAlpha(a: Float) {
        val v = a.coerceIn(0f, 1f)
        findViewById<View>(R.id.root).background?.mutate()?.alpha = (v * 255).toInt()
        findViewById<View>(R.id.top_bar).alpha = v
    }

    private fun animateChromeAlpha(to: Float) {
        val root = findViewById<View>(R.id.root)
        val topBar = findViewById<View>(R.id.top_bar)
        android.animation.ValueAnimator.ofFloat(topBar.alpha, to).apply {
            duration = 140
            addUpdateListener {
                val v = it.animatedValue as Float
                root.background?.mutate()?.alpha = (v.coerceIn(0f, 1f) * 255).toInt()
                topBar.alpha = v
            }
            start()
        }
    }

    private fun settleDismiss(snapBack: Boolean) {
        if (snapBack) {
            pager.animate().translationY(0f).alpha(1f).setDuration(140)
                .withEndAction { pager.isUserInputEnabled = true }.start()
            animateChromeAlpha(1f)
        } else {
            pager.animate().translationY(pager.height.toFloat()).alpha(0f)
                .setDuration(140).withEndAction {
                    finish()
                    overridePendingTransition(0, 0)
                }.start()
            animateChromeAlpha(0f)
        }
    }

    override fun onDestroy() {
        adapter.releaseAll()
        super.onDestroy()
    }

    companion object {
        private const val FLING_VELOCITY = 900f
        private const val MENU_FAV = 1
        private const val MENU_INFO = 2
        private const val MENU_WALLPAPER = 3
        private const val MENU_EDIT = 4
        private const val DISMISS_DISTANCE = 0.09f
        const val EXTRA_BUCKET_IDS = "bucket_ids"
        const val EXTRA_START_ID = "start_id"
        const val EXTRA_QUERY = "query"
        const val EXTRA_SORT = "sort"
        const val EXTRA_FAVORITES = "favorites"
        const val EXTRA_FILTER = "filter"
        const val EXTRA_EXCLUDE = "exclude"

        fun start(
            context: Context,
            favoritesOnly: Boolean,
            bucketIds: List<Long>?,
            startId: Long,
            query: String? = null,
            sort: MediaSort = MediaSort.DATE_DESC,
            mediaFilter: MediaFilter = MediaFilter.ALL,
            applyExclusions: Boolean = false
        ) {
            context.startActivity(Intent(context, ViewerActivity::class.java).apply {
                putExtra(EXTRA_BUCKET_IDS, bucketIds?.toLongArray())
                putExtra(EXTRA_START_ID, startId)
                putExtra(EXTRA_QUERY, query)
                putExtra(EXTRA_SORT, sort.ordinal)
                putExtra(EXTRA_FAVORITES, favoritesOnly)
                putExtra(EXTRA_FILTER, mediaFilter.ordinal)
                putExtra(EXTRA_EXCLUDE, applyExclusions)
            })
        }
    }
}
