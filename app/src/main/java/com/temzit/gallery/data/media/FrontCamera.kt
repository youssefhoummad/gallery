package com.temzit.gallery.data.media

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface

/** One lens as the phone reports it: f-number and focal length in mm. */
data class Lens(val aperture: Float, val focal: Float)

/** The lenses of this phone's front and rear cameras, read from the system camera service (no camera permission needed). */
class LensSignature(val front: List<Lens>, val rear: List<Lens>) {
    val key: String get() = (front.map { "f${it.aperture}/${it.focal}" } + rear.map { "r${it.aperture}/${it.focal}" }).joinToString(",")
}

object SelfieRule {
    /**
     * A photo is a front-camera photo when its EXIF came from this phone model and its f-number
     * matches a front lens and no rear lens (a rear lens only counts as a clash when its focal
     * length also matches, or the photo has none).
     */
    fun isFront(exifModel: String?, deviceModel: String, aperture: Double, focal: Double, sig: LensSignature): Boolean {
        if (exifModel == null || !exifModel.trim().equals(deviceModel.trim(), ignoreCase = true)) return false
        if (aperture <= 0.0) return false
        val frontMatch = sig.front.any { Math.abs(it.aperture - aperture) <= 0.06 }
        if (!frontMatch) return false
        val rearClash = sig.rear.any {
            Math.abs(it.aperture - aperture) <= 0.06 && (focal <= 0.0 || Math.abs(it.focal - focal) <= 0.3)
        }
        return !rearClash
    }
}

/** Front-camera detection from EXIF, remembered per photo so a library is read once. */
class FrontCameraDetector(private val context: Context) {

    private val sig: LensSignature by lazy { readSignature() }

    private fun readSignature(): LensSignature {
        val front = ArrayList<Lens>(); val rear = ArrayList<Lens>()
        try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            fun add(ch: CameraCharacteristics) {
                val facing = ch.get(CameraCharacteristics.LENS_FACING)
                val aps = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES) ?: return
                val fls = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) ?: floatArrayOf(0f)
                val target = when (facing) { CameraCharacteristics.LENS_FACING_FRONT -> front; CameraCharacteristics.LENS_FACING_BACK -> rear; else -> return }
                for (a in aps) for (f in fls) target.add(Lens(a, f))
            }
            for (id in cm.cameraIdList) {
                val ch = cm.getCameraCharacteristics(id)
                add(ch)
                if (Build.VERSION.SDK_INT >= 28) {
                    for (pid in ch.physicalCameraIds) try { add(cm.getCameraCharacteristics(pid)) } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) { }
        return LensSignature(front.distinct(), rear.distinct())
    }

    /** True when this phone has a front lens we can compare against. */
    val usable: Boolean get() = sig.front.isNotEmpty()

    private class Db(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "selfie_cache.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE photos(media_id INTEGER PRIMARY KEY, front INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT)")
        }
        override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}
    }

    /** One helper for the process: a detector is built per library read, and each helper used to open its own connection. */
    private fun helper(): Db = sharedDb ?: synchronized(sharedDbLock) {
        sharedDb ?: Db(context.applicationContext).also { sharedDb = it }
    }

    /** Media ids among [candidates] that were taken with the front camera. */
    fun frontIds(candidates: List<Long>): Set<Long> {
        if (!usable || candidates.isEmpty()) return emptySet()
        val db = helper().writableDatabase
        val key = sig.key + "|" + Build.MODEL
        val stored = db.rawQuery("SELECT v FROM meta WHERE k='sig'", null).use { if (it.moveToFirst()) it.getString(0) else null }
        if (stored != key) {
            db.delete("photos", null, null)
            db.insertWithOnConflict("meta", null, ContentValues().apply { put("k", "sig"); put("v", key) }, SQLiteDatabase.CONFLICT_REPLACE)
        }
        val known = HashMap<Long, Boolean>()
        db.rawQuery("SELECT media_id, front FROM photos", null).use { while (it.moveToNext()) known[it.getLong(0)] = it.getInt(1) == 1 }
        val out = HashSet<Long>()
        val base = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        db.beginTransaction()
        try {
            for (id in candidates) {
                val cached = known[id]
                val front = if (cached != null) cached else {
                    val v = readFront(ContentUris.withAppendedId(base, id))
                    db.insertWithOnConflict("photos", null, ContentValues().apply { put("media_id", id); put("front", if (v) 1 else 0) }, SQLiteDatabase.CONFLICT_REPLACE)
                    v
                }
                if (front) out.add(id)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return out
    }

    private fun readFront(uri: android.net.Uri): Boolean = try {
        context.contentResolver.openInputStream(uri)?.use { s ->
            val e = ExifInterface(s)
            SelfieRule.isFront(
                e.getAttribute(ExifInterface.TAG_MODEL), Build.MODEL,
                e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0),
                e.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0), sig
            )
        } ?: false
    } catch (_: Throwable) { false }

    companion object {
        @Volatile
        private var sharedDb: Db? = null
        private val sharedDbLock = Any()
    }
}
