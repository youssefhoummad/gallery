package com.temzit.gallery.ui.editor

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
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
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class EditorActivity : AppCompatActivity() {

    private var baseBitmap: Bitmap? = null
    private var rotation = 0
    private var cropping = false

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
            image.setImageBitmap(bmp)
        }

        findViewById<MaterialButton>(R.id.btn_rotate).setOnClickListener {
            val base = baseBitmap ?: return@setOnClickListener
            rotation = (rotation + 90) % 360
            image.setImageBitmap(rotate(base, rotation))
            if (cropping) refreshCropRect()
        }

        findViewById<MaterialButton>(R.id.btn_crop).setOnClickListener {
            if (baseBitmap == null) return@setOnClickListener
            cropping = !cropping
            cropView.visibility = if (cropping) View.VISIBLE else View.GONE
            if (cropping) cropView.post { refreshCropRect() }
        }

        findViewById<MaterialButton>(R.id.btn_save).setOnClickListener { save() }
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
                    val x = (fractions.left * rotated.width).toInt().coerceIn(0, rotated.width - 1)
                    val y = (fractions.top * rotated.height).toInt().coerceIn(0, rotated.height - 1)
                    val w = (fractions.width() * rotated.width).toInt().coerceIn(1, rotated.width - x)
                    val h = (fractions.height() * rotated.height).toInt().coerceIn(1, rotated.height - y)
                    val out = Bitmap.createBitmap(rotated, x, y, w, h)
                    writeToStore(out, uri)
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
    }
}
