package com.temzit.gallery.ui.editor

import android.content.ContentValues
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.temzit.gallery.R
import com.temzit.gallery.util.applyBottomInset
import com.temzit.gallery.util.applyTopInset
import com.temzit.gallery.util.toast
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The edit page, laid out like the reference he sent: cancel/done at the top, undo and redo
 * beside the tool name, the photo in the middle, the tool's round options over a tick-mark
 * slider, and the tools themselves along the bottom with their icons.
 */
@AndroidEntryPoint
class EditorActivity : AppCompatActivity() {

    private enum class Tool { ADJUST, CROP, FILTERS }

    private var baseBitmap: Bitmap? = null
    private var rotation = 0
    private var flipped = false
    private var filterIndex = 0
    private var filterStrength = 100f
    private val adjust = FloatArray(6)
    private var param = 0
    private var tool = Tool.ADJUST
    private var aspect: Float? = null
    private var cropFrac = RectF(0f, 0f, 1f, 1f)

    private lateinit var image: ImageView
    private lateinit var cropView: CropView
    private lateinit var ruler: RulerSlider
    private lateinit var actionRow: LinearLayout
    private lateinit var actionRow2: LinearLayout
    private lateinit var actionScroll: android.widget.HorizontalScrollView
    private lateinit var tabBar: LinearLayout
    private lateinit var title: TextView
    private lateinit var paramLabel: TextView
    private lateinit var undoButton: ImageButton
    private lateinit var redoButton: ImageButton

    private var sourceUri: Uri? = null
    private var previewJob: Job? = null
    private var draggingValue = false
    /** True when this screen came back from a recreation and the saved edits are in the fields. */
    private var restored = false

    private data class Snapshot(
        val rotation: Int, val flipped: Boolean, val filter: Int, val strength: Float,
        val adjust: FloatArray, val crop: RectF, val aspect: Float?
    )
    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()

    private val density get() = resources.displayMetrics.density
    private val onSurface get() = MaterialColors.getColor(window.decorView, com.google.android.material.R.attr.colorOnSurface, 0xFF1B1B1F.toInt())
    private val onSurfaceVariant get() = MaterialColors.getColor(window.decorView, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF8E8E93.toInt())
    private val accent get() = getColor(R.color.accent)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        image = findViewById(R.id.image)
        cropView = findViewById(R.id.crop_view)
        ruler = findViewById(R.id.ruler)
        actionRow = findViewById(R.id.action_row)
        actionRow2 = findViewById(R.id.action_row2)
        actionScroll = findViewById(R.id.action_scroll)
        tabBar = findViewById(R.id.tab_bar)
        title = findViewById(R.id.editor_title)
        paramLabel = findViewById(R.id.edit_param)
        undoButton = findViewById(R.id.btn_undo)
        redoButton = findViewById(R.id.btn_redo)

        findViewById<View>(R.id.top_bar).applyTopInset()
        findViewById<View>(R.id.tab_bar).applyBottomInset()

        sourceUri = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_URI, Uri::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_URI)
        val uri = sourceUri ?: run { finish(); return }
        restoreState(savedInstanceState)

        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeOriented(uri, 1600) }
            if (bmp == null) { toast(getString(R.string.save_failed)); finish(); return@launch }
            baseBitmap = bmp
            val savedCrop = RectF(cropFrac)
            cropView.setAspect(aspect)
            selectTool(tool)
            if (restored) {
                // selectTool re-reads the crop from the empty crop view; the saved one wins.
                cropFrac = savedCrop
                if (tool == Tool.CROP) cropView.post {
                    refreshCropRect(keep = false)
                    cropView.setCropFraction(cropFrac)
                }
            }
        }

        findViewById<View>(R.id.btn_cancel).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_done).setOnClickListener { save() }
        undoButton.setOnClickListener { undo() }
        redoButton.setOnClickListener { redo() }
        findViewById<View>(R.id.btn_compare).setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { baseBitmap?.let { image.setImageBitmap(it) }; true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { rebuildPreview(); true }
                else -> false
            }
        }
        findViewById<View>(R.id.btn_editor_more).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setItems(arrayOf(getString(R.string.adjust_reset))) { _, _ ->
                    pushUndo()
                    resetAll()
                }
                .show()
        }

        ruler.onStart = { if (!draggingValue) { draggingValue = true; pushUndo() } }
        ruler.onStop = { draggingValue = false }
        ruler.onValue = { v -> onRulerValue(v) }
        ruler.onReset = {
            when (tool) {
                Tool.ADJUST -> {
                    pushUndo()
                    adjust[param] = 0f
                    ruler.setValueSilently(0f)
                    updateRulerLabel()
                    rebuildPreview()
                }
                Tool.FILTERS -> {
                    pushUndo()
                    filterStrength = 100f
                    ruler.setValueSilently(100f)
                    updateRulerLabel()
                    rebuildPreview()
                }
                else -> Unit
            }
        }

        buildTabBar()
        updateHistoryButtons()
    }

    // ---- state across recreation -------------------------------------------

    /**
     * A tablet can rotate on this screen, and the system can rebuild the activity at any
     * time; without this the photo came back with every adjustment, crop and filter gone.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (tool == Tool.CROP) cropFrac = cropView.getCropFraction()
        outState.putInt(KEY_ROTATION, rotation)
        outState.putBoolean(KEY_FLIPPED, flipped)
        outState.putInt(KEY_FILTER, filterIndex)
        outState.putFloat(KEY_STRENGTH, filterStrength)
        outState.putFloatArray(KEY_ADJUST, adjust.copyOf())
        outState.putFloat(KEY_CROP_LEFT, cropFrac.left)
        outState.putFloat(KEY_CROP_TOP, cropFrac.top)
        outState.putFloat(KEY_CROP_RIGHT, cropFrac.right)
        outState.putFloat(KEY_CROP_BOTTOM, cropFrac.bottom)
        outState.putBoolean(KEY_HAS_ASPECT, aspect != null)
        outState.putFloat(KEY_ASPECT, aspect ?: 1f)
        outState.putInt(KEY_TOOL, tool.ordinal)
        outState.putInt(KEY_PARAM, param)
    }

    private fun restoreState(state: Bundle?) {
        if (state == null || !state.containsKey(KEY_ROTATION)) return
        rotation = state.getInt(KEY_ROTATION, 0)
        flipped = state.getBoolean(KEY_FLIPPED, false)
        filterIndex = state.getInt(KEY_FILTER, 0)
        filterStrength = state.getFloat(KEY_STRENGTH, 100f)
        state.getFloatArray(KEY_ADJUST)?.let { saved ->
            saved.copyInto(adjust, 0, 0, minOf(saved.size, adjust.size))
        }
        cropFrac = RectF(
            state.getFloat(KEY_CROP_LEFT, 0f),
            state.getFloat(KEY_CROP_TOP, 0f),
            state.getFloat(KEY_CROP_RIGHT, 1f),
            state.getFloat(KEY_CROP_BOTTOM, 1f)
        )
        aspect = if (state.getBoolean(KEY_HAS_ASPECT, false)) state.getFloat(KEY_ASPECT, 1f) else null
        param = state.getInt(KEY_PARAM, 0)
        tool = Tool.entries.getOrElse(state.getInt(KEY_TOOL, Tool.ADJUST.ordinal)) { Tool.ADJUST }
        restored = true
    }

    // ---- tools -------------------------------------------------------------

    private fun selectTool(t: Tool) {
        tool = t
        cropView.visibility = if (t == Tool.CROP) View.VISIBLE else View.GONE
        if (t == Tool.CROP) {
            cropView.post { refreshCropRect(keep = true) }
        } else if (cropView.visibility == View.GONE) {
            cropFrac = cropView.getCropFraction()
        }
        title.text = getString(
            when (t) {
                Tool.ADJUST -> R.string.editor_tool_adjust
                Tool.CROP -> R.string.editor_tool_crop
                Tool.FILTERS -> R.string.editor_tool_filters
            }
        )
        buildTabBar()
        buildActionRow()
        updateRuler()
        rebuildPreview()
    }

    private fun updateRuler() {
        when (tool) {
            Tool.ADJUST -> {
                ruler.visibility = View.VISIBLE
                ruler.min = -100f
                ruler.max = 100f
                ruler.valueText = { v -> val n = v.roundToInt(); if (n > 0) "+$n" else "$n" }
                ruler.setValueSilently(adjust[param])
            }
            Tool.FILTERS -> {
                ruler.visibility = View.VISIBLE
                ruler.min = 0f
                ruler.max = 100f
                ruler.valueText = { v -> v.roundToInt().toString() }
                ruler.setValueSilently(filterStrength)
            }
            Tool.CROP -> ruler.visibility = View.GONE
        }
        updateRulerLabel()
    }

    /** The name of what the capsule controls; the number itself lives inside the capsule. */
    private fun updateRulerLabel() {
        paramLabel.text = when (tool) {
            Tool.ADJUST -> paramName(param)
            Tool.FILTERS -> getString(R.string.filter_strength)
            else -> ""
        }
        ruler.contentDescription = when (tool) {
            Tool.ADJUST -> "${paramName(param)} ${signed(adjust[param])}"
            Tool.FILTERS -> "${getString(R.string.filter_strength)} ${filterStrength.roundToInt()}"
            else -> ""
        }
    }

    private fun paramName(i: Int): String = getString(
        when (i) {
            0 -> R.string.adjust_brightness
            1 -> R.string.adjust_exposure
            2 -> R.string.adjust_contrast
            3 -> R.string.adjust_saturation
            4 -> R.string.adjust_hue
            else -> R.string.adjust_shadows
        }
    )

    private fun onRulerValue(v: Float) {
        when (tool) {
            Tool.ADJUST -> {
                adjust[param] = v
                updateRulerLabel()
                schedulePreview()
            }
            Tool.FILTERS -> {
                filterStrength = v
                updateRulerLabel()
                schedulePreview()
            }
            else -> Unit
        }
    }

    private fun signed(v: Float): String {
        val n = v.roundToInt()
        return when {
            n > 0 -> "+$n"
            else -> "$n"
        }
    }

    /** The round options above the slider; what they are depends on the tool. */
    private fun buildActionRow() {
        actionRow.removeAllViews()
        actionRow2.removeAllViews()
        actionRow2.visibility = View.GONE
        when (tool) {
            Tool.ADJUST -> {
                for (i in 0 until 6) {
                    actionRow.addView(chip(paramName(i), i == param) {
                        param = i
                        updateRuler()
                        buildActionRow()
                    })
                }
            }
            Tool.FILTERS -> {
                for (i in FILTER_NAMES.indices) {
                    actionRow.addView(chip(getString(FILTER_NAMES[i]), i == filterIndex) {
                        pushUndo()
                        filterIndex = i
                        buildActionRow()
                        updateRuler()
                        rebuildPreview()
                    })
                }
            }
            Tool.CROP -> {
                actionRow.addView(circleButton(R.drawable.ic_rotate_left, getString(R.string.rotate_left)) { rotateBy(-90) })
                actionRow.addView(circleButton(R.drawable.ic_rotate_right, getString(R.string.rotate_right)) { rotateBy(90) })
                actionRow.addView(circleButton(R.drawable.ic_flip, getString(R.string.flip)) { flipImage() })
                actionRow2.visibility = View.VISIBLE
                for ((label, value) in ASPECTS) {
                    actionRow2.addView(chip(getString(label), aspect == value) {
                        pushUndo()
                        aspect = value
                        cropView.setAspect(value)
                        buildActionRow()
                    })
                }
            }
        }
        scrollRowToStart()
    }

    /** The row starts at its first option: in RTL that is the right-hand end. */
    private fun scrollRowToStart() {
        actionScroll.post {
            val max = (actionRow.width - actionScroll.width).coerceAtLeast(0)
            val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            actionScroll.scrollTo(if (rtl) max else 0, 0)
        }
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): View {
        val box = FrameLayout(this)
        val size = (52 * density).toInt()
        val lp = LinearLayout.LayoutParams(size, size)
        lp.marginEnd = (6 * density).toInt()
        box.layoutParams = lp
        box.background = getDrawable(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
        val text = TextView(this).apply {
            this.text = label
            gravity = Gravity.CENTER
            textSize = 11f
            maxLines = 2
            setTextColor(if (selected) 0xFFFFFFFF.toInt() else onSurfaceVariant)
            setPadding((6 * density).toInt(), 0, (6 * density).toInt(), 0)
        }
        box.addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        box.isClickable = true
        box.setOnClickListener { onClick() }
        return box
    }

    private fun circleButton(icon: Int, description: String, onClick: () -> Unit): View {
        val button = ImageButton(this)
        val size = (52 * density).toInt()
        val lp = LinearLayout.LayoutParams(size, size)
        lp.marginEnd = (10 * density).toInt()
        button.layoutParams = lp
        button.setImageResource(icon)
        button.imageTintList = ColorStateList.valueOf(onSurface)
        button.background = getDrawable(R.drawable.bg_chip)
        button.contentDescription = description
        button.setOnClickListener { onClick() }
        return button
    }

    private fun buildTabBar() {
        tabBar.removeAllViews()
        val items = listOf(
            Triple(Tool.ADJUST, R.drawable.ic_adjust_tool, R.string.editor_tool_adjust),
            Triple(Tool.CROP, R.drawable.ic_crop_tool, R.string.editor_tool_crop),
            Triple(Tool.FILTERS, R.drawable.ic_filter_tool, R.string.editor_tool_filters)
        )
        val ids = intArrayOf(R.id.tab_adjust, R.id.tab_crop, R.id.tab_filters)
        items.forEachIndexed { index, (t, icon, label) ->
            val selected = t == tool
            val column = LinearLayout(this).apply {
                id = ids[index]
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { selectTool(t) }
            }
            val holder = FrameLayout(this)
            // Square, so the selected circle stays a circle instead of stretching to the column.
            val holderSize = (44 * density).toInt()
            column.addView(holder, LinearLayout.LayoutParams(holderSize, holderSize))
            if (selected) holder.background = getDrawable(R.drawable.bg_tab_circle)
            val iconView = ImageView(this)
            iconView.setImageResource(icon)
            iconView.imageTintList = ColorStateList.valueOf(if (selected) 0xFFFFFFFF.toInt() else onSurfaceVariant)
            val iconSize = (24 * density).toInt()
            holder.addView(iconView, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
            val text = TextView(this).apply {
                this.text = getString(label)
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(if (selected) accent else onSurfaceVariant)
                if (selected) setTypeface(typeface, Typeface.BOLD)
                setPadding(0, (3 * density).toInt(), 0, 0)
            }
            column.addView(text, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            tabBar.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    // ---- edits -------------------------------------------------------------

    private fun rotateBy(degrees: Int) {
        pushUndo()
        rotation = ((rotation + degrees) % 360 + 360) % 360
        rebuildPreview()
        if (tool == Tool.CROP) cropView.post { refreshCropRect(keep = true) }
    }

    private fun flipImage() {
        pushUndo()
        flipped = !flipped
        rebuildPreview()
        if (tool == Tool.CROP) cropView.post { refreshCropRect(keep = true) }
    }

    private fun resetAll() {
        rotation = 0
        flipped = false
        filterIndex = 0
        filterStrength = 100f
        for (i in adjust.indices) adjust[i] = 0f
        aspect = null
        cropView.setAspect(null)
        cropFrac = RectF(0f, 0f, 1f, 1f)
        if (tool == Tool.CROP) cropView.post { refreshCropRect(keep = false) }
        buildActionRow()
        updateRuler()
        rebuildPreview()
    }

    private fun refreshCropRect(keep: Boolean) {
        val base = baseBitmap ?: return
        val upright = transform(base)
        val rect = displayedRect(upright.width, upright.height)
        if (upright !== base) upright.recycle()
        cropView.setDisplayRect(rect, keepFraction = keep)
    }

    /** Where the image sits inside the crop view: both fill the same padded frame. */
    private fun displayedRect(bw: Int, bh: Int): RectF {
        val vw = cropView.width.toFloat()
        val vh = cropView.height.toFloat()
        if (vw <= 0f || vh <= 0f || bw <= 0 || bh <= 0) return RectF(0f, 0f, 1f, 1f)
        val scale = minOf(vw / bw, vh / bh)
        val dw = bw * scale
        val dh = bh * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        return RectF(left, top, left + dw, top + dh)
    }

    // ---- preview and output ------------------------------------------------

    private fun schedulePreview() {
        previewJob?.cancel()
        previewJob = lifecycleScope.launch {
            delay(70)
            rebuildPreview()
        }
    }

    private fun transform(src: Bitmap): Bitmap {
        if (rotation == 0 && !flipped) return src
        val m = Matrix()
        if (flipped) m.postScale(-1f, 1f)
        if (rotation != 0) m.postRotate(rotation.toFloat())
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun hasColor(): Boolean = filterIndex != 0 || adjust.any { abs(it) > 0.01f }

    private fun rebuildPreview() {
        val base = baseBitmap ?: return
        val upright = transform(base)
        val shown = if (hasColor()) applyColor(upright) else upright
        if (upright !== base && upright !== shown) upright.recycle()
        image.setImageBitmap(shown)
    }

    private fun applyColor(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(buildColorMatrix())
        canvas.drawBitmap(src, 0f, 0f, paint)
        if (abs(adjust[SHADOWS]) > 0.5f) applyShadowCurve(out, adjust[SHADOWS])
        return out
    }

    private fun buildColorMatrix(): ColorMatrix {
        val m = ColorMatrix()
        filterMatrix(filterIndex, filterStrength / 100f)?.let { m.postConcat(it) }

        val gain = 2.0.pow((adjust[EXPOSURE] / 100.0) * 1.5).toFloat()
        if (abs(gain - 1f) > 0.001f) m.postConcat(ColorMatrix().apply { setScale(gain, gain, gain, 1f) })

        val c = 1f + adjust[CONTRAST] / 100f * 0.8f
        if (abs(c - 1f) > 0.001f) {
            val t = (1f - c) * 127.5f
            m.postConcat(ColorMatrix(floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f
            )))
        }

        val b = adjust[BRIGHTNESS] / 100f * 80f
        if (abs(b) > 0.01f) {
            m.postConcat(ColorMatrix(floatArrayOf(
                1f, 0f, 0f, 0f, b,
                0f, 1f, 0f, 0f, b,
                0f, 0f, 1f, 0f, b,
                0f, 0f, 0f, 1f, 0f
            )))
        }

        val sat = 1f + adjust[SATURATION] / 100f
        if (abs(sat - 1f) > 0.001f) m.postConcat(ColorMatrix().apply { setSaturation(sat) })

        if (abs(adjust[HUE]) > 0.01f) m.postConcat(hueMatrix(adjust[HUE] / 100f * 180f))
        return m
    }

    private fun filterMatrix(index: Int, s: Float): ColorMatrix? = when (index) {
        1 -> ColorMatrix().apply { setSaturation(1f + 0.8f * s) }
        2 -> ColorMatrix(floatArrayOf(
            1f + 0.14f * s, 0f, 0f, 0f, 10f * s,
            0f, 1f + 0.02f * s, 0f, 0f, 2f * s,
            0f, 0f, 1f - 0.12f * s, 0f, -8f * s,
            0f, 0f, 0f, 1f, 0f
        ))
        3 -> ColorMatrix(floatArrayOf(
            1f - 0.12f * s, 0f, 0f, 0f, -8f * s,
            0f, 1f, 0f, 0f, 2f * s,
            0f, 0f, 1f + 0.14f * s, 0f, 10f * s,
            0f, 0f, 0f, 1f, 0f
        ))
        4 -> ColorMatrix().apply { setSaturation(1f - s) }
        5 -> {
            val c = 1f - 0.28f * s
            val t = (1f - c) * 127.5f + 14f * s
            ColorMatrix(floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f
            ))
        }
        else -> null
    }

    private fun hueMatrix(degrees: Float): ColorMatrix {
        val rad = Math.toRadians(degrees.toDouble())
        val cos = Math.cos(rad).toFloat()
        val sin = Math.sin(rad).toFloat()
        val lr = 0.213f; val lg = 0.715f; val lb = 0.072f
        return ColorMatrix(floatArrayOf(
            lr + cos * (1 - lr) + sin * (-lr), lg + cos * (-lg) + sin * (-lg), lb + cos * (-lb) + sin * (1 - lb), 0f, 0f,
            lr + cos * (-lr) + sin * 0.143f, lg + cos * (1 - lg) + sin * 0.140f, lb + cos * (-lb) + sin * (-0.283f), 0f, 0f,
            lr + cos * (-lr) + sin * (-(1 - lr)), lg + cos * (-lg) + sin * lg, lb + cos * (1 - lb) + sin * lb, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        ))
    }

    private fun applyShadowCurve(bmp: Bitmap, amount: Float) {
        val gamma = 1f - (amount / 100f) * 0.6f
        val lut = IntArray(256)
        for (i in 0..255) lut[i] = (Math.pow(i / 255.0, gamma.toDouble()) * 255.0).roundToInt().coerceIn(0, 255)
        val width = bmp.width
        val strip = 64
        val buf = IntArray(width * strip)
        var y = 0
        while (y < bmp.height) {
            val rows = minOf(strip, bmp.height - y)
            bmp.getPixels(buf, 0, width, 0, y, width, rows)
            val n = width * rows
            for (i in 0 until n) {
                val c = buf[i]
                val a = c ushr 24 and 0xFF
                val r = lut[c ushr 16 and 0xFF]
                val g = lut[c ushr 8 and 0xFF]
                val b = lut[c and 0xFF]
                buf[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            bmp.setPixels(buf, 0, width, 0, y, width, rows)
            y += rows
        }
    }

    // ---- undo / redo -------------------------------------------------------

    private fun snapshot(): Snapshot {
        if (tool == Tool.CROP) cropFrac = cropView.getCropFraction()
        return Snapshot(rotation, flipped, filterIndex, filterStrength, adjust.copyOf(), RectF(cropFrac), aspect)
    }

    private fun pushUndo() {
        if (baseBitmap == null) return
        undoStack.addLast(snapshot())
        if (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
        updateHistoryButtons()
    }

    private fun restore(s: Snapshot) {
        rotation = s.rotation
        flipped = s.flipped
        filterIndex = s.filter
        filterStrength = s.strength
        s.adjust.copyInto(adjust)
        cropFrac = RectF(s.crop)
        aspect = s.aspect
        cropView.setAspect(s.aspect)
        if (tool == Tool.CROP) {
            cropView.post {
                refreshCropRect(keep = false)
                cropView.setCropFraction(cropFrac)
            }
        }
        buildActionRow()
        updateRuler()
        rebuildPreview()
        updateHistoryButtons()
    }

    private fun undo() {
        val s = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(snapshot())
        restore(s)
    }

    private fun redo() {
        val s = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(snapshot())
        restore(s)
    }

    private fun updateHistoryButtons() {
        undoButton.alpha = if (undoStack.isEmpty()) 0.3f else 1f
        redoButton.alpha = if (redoStack.isEmpty()) 0.3f else 1f
        undoButton.imageTintList = ColorStateList.valueOf(onSurfaceVariant)
        redoButton.imageTintList = ColorStateList.valueOf(onSurfaceVariant)
    }

    // ---- saving ------------------------------------------------------------

    private fun save() {
        val uri = sourceUri ?: return
        val fractions = if (tool == Tool.CROP) cropView.getCropFraction() else cropFrac
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val full = decodeOriented(uri, 3000) ?: return@withContext false
                    val upright = transform(full)
                    if (upright !== full) full.recycle()
                    val x = (fractions.left * upright.width).toInt().coerceIn(0, upright.width - 1)
                    val y = (fractions.top * upright.height).toInt().coerceIn(0, upright.height - 1)
                    val w = (fractions.width() * upright.width).toInt().coerceIn(1, upright.width - x)
                    val h = (fractions.height() * upright.height).toInt().coerceIn(1, upright.height - y)
                    val cropped = Bitmap.createBitmap(upright, x, y, w, h)
                    if (cropped !== upright) upright.recycle()
                    val out = if (hasColor()) applyColor(cropped) else cropped
                    val written = writeToStore(out, uri)
                    if (out !== cropped) cropped.recycle()
                    out.recycle()
                    written
                } catch (_: Exception) { false }
            }
            if (ok) {
                toast(getString(R.string.saved_copy))
                setResult(RESULT_OK)
                finish()
            } else {
                toast(getString(R.string.save_failed))
            }
        }
    }

    private fun sourceRelativePath(src: Uri): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        return try {
            contentResolver.query(src, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?.takeIf { it.isNotBlank() }
        } catch (_: Exception) { null }
    }

    @Suppress("DEPRECATION")
    private fun sourceDirectory(src: Uri): java.io.File? = try {
        contentResolver.query(src, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?.let { java.io.File(it).parentFile }
    } catch (_: Exception) { null }

    private fun writeToStore(bitmap: Bitmap, src: Uri): Boolean {
        val name = "edited_" + System.currentTimeMillis() + ".jpg"
        val now = System.currentTimeMillis()
        if (Build.VERSION.SDK_INT >= 29) {
            val candidates = listOfNotNull(sourceRelativePath(src), "Pictures/المعرض").distinct()
            for (path in candidates) {
                var target: Uri? = null
                try {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH, path)
                        put(MediaStore.Images.Media.DATE_TAKEN, now)
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    target = contentResolver.insert(
                        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values
                    ) ?: continue
                    val written = contentResolver.openOutputStream(target)?.use {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)
                    } ?: false
                    if (!written) { contentResolver.delete(target, null, null); continue }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(target, values, null, null)
                    return true
                } catch (_: Exception) {
                    target?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) { } }
                }
            }
            return false
        }
        val dir = sourceDirectory(src)
        if (dir != null && dir.canWrite()) {
            try {
                val file = java.io.File(dir, name)
                java.io.FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                android.media.MediaScannerConnection.scanFile(
                    applicationContext, arrayOf(file.absolutePath), arrayOf("image/jpeg"), null
                )
                return true
            } catch (_: Exception) { }
        }
        @Suppress("DEPRECATION")
        return MediaStore.Images.Media.insertImage(contentResolver, bitmap, name, null) != null
    }

    private fun decodeOriented(uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim && bounds.outHeight / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        val exif = try {
            contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
        } catch (_: IOException) { null } ?: return raw
        return when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotateBitmap(raw, 90)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotateBitmap(raw, 180)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotateBitmap(raw, 270)
            else -> raw
        }
    }

    private fun rotateBitmap(src: Bitmap, deg: Int): Bitmap {
        if (deg == 0) return src
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    companion object {
        const val EXTRA_URI = "uri"
        private const val KEY_ROTATION = "edit_rotation"
        private const val KEY_FLIPPED = "edit_flipped"
        private const val KEY_FILTER = "edit_filter"
        private const val KEY_STRENGTH = "edit_strength"
        private const val KEY_ADJUST = "edit_adjust"
        private const val KEY_CROP_LEFT = "edit_crop_left"
        private const val KEY_CROP_TOP = "edit_crop_top"
        private const val KEY_CROP_RIGHT = "edit_crop_right"
        private const val KEY_CROP_BOTTOM = "edit_crop_bottom"
        private const val KEY_HAS_ASPECT = "edit_has_aspect"
        private const val KEY_ASPECT = "edit_aspect"
        private const val KEY_TOOL = "edit_tool"
        private const val KEY_PARAM = "edit_param"
        private const val BRIGHTNESS = 0
        private const val EXPOSURE = 1
        private const val CONTRAST = 2
        private const val SATURATION = 3
        private const val HUE = 4
        private const val SHADOWS = 5

        private val FILTER_NAMES = intArrayOf(
            R.string.filter_none, R.string.filter_vivid, R.string.filter_warm,
            R.string.filter_cool, R.string.filter_mono, R.string.filter_fade
        )
        private val ASPECTS: List<Pair<Int, Float?>> by lazy {
            listOf(
                R.string.aspect_free to null,
                R.string.aspect_square to 1f,
                R.string.aspect_4_3 to 4f / 3f,
                R.string.aspect_3_4 to 3f / 4f,
                R.string.aspect_16_9 to 16f / 9f
            )
        }
    }
}
