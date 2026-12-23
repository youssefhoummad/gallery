package com.temzit.gallery.data.media

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Point
import android.os.Build
import android.provider.MediaStore
import android.view.WindowManager
import androidx.exifinterface.media.ExifInterface

/**
 * Screenshot detection beyond the file name: an image at exactly the screen resolution
 * (either orientation) with no camera EXIF also counts as a screenshot. Results are cached.
 */
class ScreenshotDetector(private val context: Context) {

    /** Candidate screen sizes as (short side, long side) in pixels. */
    val pairs: List<Pair<Int, Int>> by lazy {
        val out = LinkedHashSet<Pair<Int, Int>>()
        try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (Build.VERSION.SDK_INT >= 30) {
                val b = wm.maximumWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) out.add(minOf(b.width(), b.height()) to maxOf(b.width(), b.height()))
            }
            @Suppress("DEPRECATION")
            val p = Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(p)
            if (p.x > 0 && p.y > 0) out.add(minOf(p.x, p.y) to maxOf(p.x, p.y))
        } catch (_: Throwable) { }
        out.toList()
    }

    // The app version is part of the signature so a version upgrade re-derives the cache.
    private val sig: String get() = pairs.joinToString(",") { "${it.first}x${it.second}" } + "|v" + appVersion
    private val appVersion: Long get() = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toLong()
    } catch (_: Throwable) { 0L }

    fun nameMatch(name: String, bucket: String): Boolean = nameMatches(name, bucket)

    companion object {
        @Volatile
        private var sharedDb: Db? = null
        private val sharedDbLock = Any()

        /** The name/folder rule alone: the safe fallback when EXIF or the cache fails. */
        fun nameMatches(name: String, bucket: String): Boolean =
            name.contains("creenshot", ignoreCase = true) || name.contains("screen_shot", ignoreCase = true) ||
                name.contains("screencap", ignoreCase = true) || name.contains("لقط") ||
                bucket.contains("creenshot", ignoreCase = true) || bucket.contains("لقط")
    }

    fun matchesSize(w: Int, h: Int): Boolean =
        pairs.any { (w == it.first && h == it.second) || (w == it.second && h == it.first) }

    fun keep(name: String, bucket: String, w: Int, h: Int, id: Long): Boolean {
        if (nameMatch(name, bucket)) return true
        if (!matchesSize(w, h)) return false
        return exifless(id)
    }

    private class Db(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "screenshot_cache.db", null, 3) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE photos(media_id INTEGER PRIMARY KEY, shot INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT)")
            db.execSQL("CREATE TABLE manual(media_id INTEGER PRIMARY KEY)")
            db.execSQL("CREATE TABLE removed(media_id INTEGER PRIMARY KEY)")
        }
        override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
            if (o < 2) db.execSQL("CREATE TABLE IF NOT EXISTS manual(media_id INTEGER PRIMARY KEY)")
            if (o < 3) db.execSQL("CREATE TABLE IF NOT EXISTS removed(media_id INTEGER PRIMARY KEY)")
        }
    }

    /**
     * One helper for the whole process. A fresh SQLiteOpenHelper per call (the old shape)
     * opened a new database connection for every photo that needed an EXIF check and for
     * every screenshots-collection read, and none of them was ever closed: on a large
     * library that is thousands of live handles and a slow collection screen.
     */
    private fun helper(): Db = sharedDb ?: synchronized(sharedDbLock) {
        sharedDb ?: Db(context.applicationContext).also { sharedDb = it }
    }

    /** Photos the user filed into the screenshots collection by hand. */
    fun manualIds(): Set<Long> {
        val out = HashSet<Long>()
        helper().readableDatabase.rawQuery("SELECT media_id FROM manual", null)
            .use { while (it.moveToNext()) out.add(it.getLong(0)) }
        return out
    }

    /** Photos the user removed from the screenshots collection by hand (auto-detected ones). */
    fun removedIds(): Set<Long> {
        val out = HashSet<Long>()
        helper().readableDatabase.rawQuery("SELECT media_id FROM removed", null)
            .use { while (it.moveToNext()) out.add(it.getLong(0)) }
        return out
    }

    fun addManual(ids: Collection<Long>) {
        val db = helper().writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                db.insertWithOnConflict("manual", null, ContentValues().apply { put("media_id", id) }, SQLiteDatabase.CONFLICT_IGNORE)
                db.delete("removed", "media_id = ?", arrayOf(id.toString()))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun removeManual(ids: Collection<Long>) {
        val db = helper().writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                db.delete("manual", "media_id = ?", arrayOf(id.toString()))
                db.insertWithOnConflict("removed", null, ContentValues().apply { put("media_id", id) }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private val cache = HashMap<Long, Boolean>()
    private var loaded = false

    @Synchronized
    private fun exifless(id: Long): Boolean {
        // Answer from memory first: the usual case is a photo already decided in this pass.
        if (loaded) cache[id]?.let { return it }
        val db = helper().writableDatabase
        if (!loaded) {
            val stored = db.rawQuery("SELECT v FROM meta WHERE k='sig'", null).use { if (it.moveToFirst()) it.getString(0) else null }
            if (stored != sig) {
                db.delete("photos", null, null)
                db.insertWithOnConflict("meta", null, ContentValues().apply { put("k", "sig"); put("v", sig) }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.rawQuery("SELECT media_id, shot FROM photos", null).use { while (it.moveToNext()) cache[it.getLong(0)] = it.getInt(1) == 1 }
            loaded = true
        }
        val v = readExifless(id)
        db.insertWithOnConflict("photos", null, ContentValues().apply { put("media_id", id); put("shot", if (v) 1 else 0) }, SQLiteDatabase.CONFLICT_REPLACE)
        cache[id] = v
        return v
    }

    private fun readExifless(id: Long): Boolean = try {
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), id)
        context.contentResolver.openInputStream(uri)?.use { s ->
            val e = ExifInterface(s)
            e.getAttribute(ExifInterface.TAG_MAKE) == null &&
                e.getAttribute(ExifInterface.TAG_MODEL) == null &&
                e.getAttribute(ExifInterface.TAG_F_NUMBER) == null
        } ?: false
    } catch (_: Throwable) { false }
}
