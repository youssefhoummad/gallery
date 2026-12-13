package com.temzit.gallery.ui.editor

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import com.temzit.gallery.util.applyBottomInset
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.lifecycleScope
import com.temzit.gallery.R
import com.temzit.gallery.util.toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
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

@AndroidEntryPoint
class EditorActivity : AppCompatActivity() {

    private var baseBitmap: Bitmap? = null
    private var rotation = 0
    private var cropping = false

    // Brightness, exposure, contrast, saturation, hue, shadows: each -100..100, 0 = untouched.
    private val adjust = FloatArray(6)
    private var previewJob: Job? = null

    private lateinit var image: ImageView
    private lateinit var cropView: CropView
    private var sourceUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        image = findViewById(R.id.image)
        cropView = findViewById(R.id.crop_view)
        findViewById<View>(R.id.bottom_bar).applyBottomInset()

        sourceUri = if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_URI, Uri::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_URI)

        val uri = sourceUri ?: run { finish(); return }

        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { decodeOriented(uri, 1600) }
            if (bmp == null) { toast(getString(R.string.save_failed)); finish(); return@launch }
            baseBitmap = bmp
            rebuildPreview()
        }

        findViewById<MaterialButton>(R.id.btn_rotate).setOnClickListener {
            if (baseBitmap == null) return@setOnClickListener
            rotation = (rotation + 90) % 360
            rebuildPreview()
            if (cropping) refreshCropRect()
        }

        findViewById<MaterialButton>(R.id.btn_crop).setOnClickListener {
            if (baseBitmap == null) return@setOnClickListener
            cropping = !cropping
            cropView.visibility = if (cropping) View.VISIBLE else View.GONE
            if (cropping) cropView.post { refreshCropRect() }
        }

        findViewById<MaterialButton>(R.id.btn_adjust).setOnClickListener {
            val panel = findViewById<View>(R.id.adjust_panel)
            panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        slider(R.id.slider_brightness, BRIGHTNESS)
        slider(R.id.slider_exposure, EXPOSURE)
        slider(R.id.slider_contrast, CONTRAST)
        slider(R.id.slider_saturation, SATURATION)
        slider(R.id.slider_hue, HUE)
        slider(R.id.slider_shadows, SHADOWS)

        findViewById<MaterialButton>(R.id.btn_adjust_reset).setOnClickListener {
            for (id in intArrayOf(
                R.id.slider_brightness, R.id.slider_exposure, R.id.slider_contrast,
                R.id.slider_saturation, R.id.slider_hue, R.id.slider_shadows
            )) findViewById<Slider>(id).value = 0f
            rebuildPreview()
        }

        findViewById<MaterialButton>(R.id.btn_save).setOnClickListener { save() }
    }

    private fun slider(id: Int, index: Int) {
        findViewById<Slider>(id).addOnChangeListener { _, value, _ ->
            adjust[index] = value
            schedulePreview()
        }
    }

    /** The preview follows the sliders, but not on every single step. */
    private fun schedulePreview() {
        previewJob?.cancel()
        previewJob = lifecycleScope.launch {
            delay(90)
            rebuildPreview()
        }
    }

    private fun hasAdjust(): Boolean = adjust.any { abs(it) > 0.01f }

    private fun rebuildPreview() {
        val base = baseBitmap ?: return
        val upright = rotate(base, rotation)
        val shown = if (hasAdjust()) applyAdjust(upright) else upright
        if (upright !== base && upright !== shown) upright.recycle()
        image.setImageBitmap(shown)
    }

    private fun refreshCropRect() {
        val base = baseBitmap ?: return
        val shown = rotate(base, rotation)
        val rect = displayedRect(shown.width, shown.height)
        cropView.setDisplayRect(rect)
    }

    private fun displayedRect(bw: Int, bh: Int): RectF {
        val vw = image.width.toFloat()
        val vh = image.height.toFloat()
        val scale = minOf(vw / bw, vh / bh)
        val dw = bw * scale
        val dh = bh * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        return RectF(left, top, left + dw, top + dh)
    }

    private fun save() {
        val uri = sourceUri ?: return
        val fractions = if (cropping) cropView.getCropFraction() else RectF(0f, 0f, 1f, 1f)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val full = decodeOriented(uri, 3000) ?: return@withContext false
                    val rotated = rotate(full, rotation)
                    if (rotated !== full) full.recycle()
                    val x = (fractions.left * rotated.width).toInt().coerceIn(0, rotated.width - 1)
                    val y = (fractions.top * rotated.height).toInt().coerceIn(0, rotated.height - 1)
                    val w = (fractions.width() * rotated.width).toInt().coerceIn(1, rotated.width - x)
                    val h = (fractions.height() * rotated.height).toInt().coerceIn(1, rotated.height - y)
                    val cropped = Bitmap.createBitmap(rotated, x, y, w, h)
                    if (cropped !== rotated) rotated.recycle()
                    val out = if (hasAdjust()) applyAdjust(cropped) else cropped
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

    // ---- adjustments -------------------------------------------------------

    /** One pass through a colour matrix: exposure, contrast, brightness, saturation, hue. */
    private fun buildColorMatrix(): ColorMatrix {
        val m = ColorMatrix()

        val gain = 2.0.pow((adjust[EXPOSURE] / 100.0) * 1.5).toFloat()
        if (abs(gain - 1f) > 0.001f) {
            m.postConcat(ColorMatrix().apply { setScale(gain, gain, gain, 1f) })
        }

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
        if (abs(sat - 1f) > 0.001f) {
            m.postConcat(ColorMatrix().apply { setSaturation(sat) })
        }

        if (abs(adjust[HUE]) > 0.01f) {
            m.postConcat(hueMatrix(adjust[HUE] / 100f * 180f))
        }
        return m
    }

    private fun hueMatrix(degrees: Float): ColorMatrix {
        val rad = Math.toRadians(degrees.toDouble())
        val cos = Math.cos(rad).toFloat()
        val sin = Math.sin(rad).toFloat()
        val lr = 0.213f
        val lg = 0.715f
        val lb = 0.072f
        return ColorMatrix(floatArrayOf(
            lr + cos * (1 - lr) + sin * (-lr), lg + cos * (-lg) + sin * (-lg), lb + cos * (-lb) + sin * (1 - lb), 0f, 0f,
            lr + cos * (-lr) + sin * 0.143f, lg + cos * (1 - lg) + sin * 0.140f, lb + cos * (-lb) + sin * (-0.283f), 0f, 0f,
            lr + cos * (-lr) + sin * (-(1 - lr)), lg + cos * (-lg) + sin * lg, lb + cos * (1 - lb) + sin * lb, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        ))
    }

    private fun applyAdjust(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(buildColorMatrix())
        canvas.drawBitmap(src, 0f, 0f, paint)
        if (abs(adjust[SHADOWS]) > 0.5f) applyShadowCurve(out, adjust[SHADOWS])
        return out
    }

    /** Shadows are not a linear operation, so they run as a curve over the pixels, strip by strip. */
    private fun applyShadowCurve(bmp: Bitmap, amount: Float) {
        val gamma = 1f - (amount / 100f) * 0.6f
        val lut = IntArray(256)
        for (i in 0..255) {
            lut[i] = (Math.pow(i / 255.0, gamma.toDouble()) * 255.0).roundToInt().coerceIn(0, 255)
        }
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

    // ---- output ------------------------------------------------------------

    /** Folder of the original (Android 10+: relative path like "DCIM/Camera/"). */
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
            // Same folder as the original; fall back to Pictures/المعرض if the system
            // refuses that folder (e.g. the original is not under DCIM or Pictures).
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
        // Android 9 and below: write the file beside the original, then index it.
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
        while (bounds.outWidth / (sample * 2) >= maxDim && bounds.outHeight / (sample * 2) >= maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        val exif = try {
            contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
        } catch (_: IOException) { null } ?: return raw
        return when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> rotate(raw, 90)
            ExifInterface.ORIENTATION_ROTATE_180 -> rotate(raw, 180)
            ExifInterface.ORIENTATION_ROTATE_270 -> rotate(raw, 270)
            else -> raw
        }
    }

    private fun rotate(src: Bitmap, deg: Int): Bitmap {
        if (deg == 0) return src
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    companion object {
        const val EXTRA_URI = "uri"
        private const val BRIGHTNESS = 0
        private const val EXPOSURE = 1
        private const val CONTRAST = 2
        private const val SATURATION = 3
        private const val HUE = 4
        private const val SHADOWS = 5
    }
}
