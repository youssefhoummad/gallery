package com.temzit.gallery.data.media

import android.provider.MediaStore

/**
 * SQL pieces for the screenshots collection. The collection is a union of independent
 * queries: [base] always runs (file names, screenshot folder ids, manually tagged photos),
 * [dims] is a best-effort extra (exact screen resolution). Bucket ids are resolved in
 * Kotlin beforehand because some MediaProvider builds (MIUI) reject bucket_display_name
 * inside a hand-built selection, which silently emptied the collection.
 */
object ScreensQuery {
    private val NAME = MediaStore.Files.FileColumns.DISPLAY_NAME
    private val BUCKET_ID = MediaStore.Files.FileColumns.BUCKET_ID
    private val ID = MediaStore.Files.FileColumns._ID
    private val W = MediaStore.Files.FileColumns.WIDTH
    private val H = MediaStore.Files.FileColumns.HEIGHT

    /** File-name patterns only: the last-resort selection when even the base query is rejected. */
    fun namesOnly(): String =
        " ($NAME LIKE '%creenshot%' OR $NAME LIKE '%screen_shot%' OR $NAME LIKE '%screencap%' OR $NAME LIKE '%لقطة%')"

    /** Always-safe union base: name patterns, screenshot folder ids, manual tags. No size columns. */
    fun base(bucketIds: Collection<Long>, manualIds: Set<Long>): String {
        var s = namesOnly().removeSuffix(")")
        if (bucketIds.isNotEmpty()) s += " OR $BUCKET_ID IN (" + bucketIds.take(500).joinToString(",") + ")"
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
