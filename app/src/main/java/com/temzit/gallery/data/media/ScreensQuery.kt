package com.temzit.gallery.data.media

import android.provider.MediaStore

/**
 * SQL pieces for the screenshots collection. The collection is a union of two queries:
 * [base] always runs (names, folder names, manually tagged photos - nothing a picky
 * MediaProvider can reject), [dims] is a best-effort extra (exact screen resolution).
 */
object ScreensQuery {
    private val NAME = MediaStore.Files.FileColumns.DISPLAY_NAME
    private val BUCKET = MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME
    private val ID = MediaStore.Files.FileColumns._ID
    private val W = MediaStore.Files.FileColumns.WIDTH
    private val H = MediaStore.Files.FileColumns.HEIGHT

    /** Always-safe union base: file/folder name patterns plus manually tagged photos. */
    fun base(manualIds: Set<Long>): String {
        var s = " ($NAME LIKE '%creenshot%' OR $NAME LIKE '%screen_shot%' OR $NAME LIKE '%screencap%'" +
            " OR $NAME LIKE '%لقطة%' OR $BUCKET LIKE '%creenshot%'"
        if (manualIds.isNotEmpty()) s += " OR $ID IN (" + manualIds.take(2000).joinToString(",") + ")"
        return "$s)"
    }

    /** Best-effort clause: exactly the screen resolution, either orientation. Null when unknown. */
    fun dims(pairs: List<Pair<Int, Int>>): Pair<String, List<String>>? {
        if (pairs.isEmpty()) return null
        val a = ArrayList<String>(pairs.size * 4)
        var s = " ("
        pairs.forEachIndexed { i, p ->
            if (i > 0) s += " OR"
            s += " ($W = ? AND $H = ?) OR ($W = ? AND $H = ?)"
            a += p.first.toString(); a += p.second.toString()
            a += p.second.toString(); a += p.first.toString()
        }
        return "$s)" to a
    }
}
