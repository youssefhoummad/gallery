package com.temzit.gallery.data.media

import android.net.Uri

enum class MediaType { IMAGE, VIDEO }

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val dateTaken: Long,
    val type: MediaType,
    val durationMs: Long,
    val bucketId: Long,
    val bucketName: String?,
    val displayName: String?,
    val size: Long,
    val width: Int,
    val height: Int,
    val mimeType: String?,
    val expiresAtMs: Long = 0L,
    val isFavorite: Boolean = false
)

data class IdDate(val id: Long, val dateTaken: Long, val type: MediaType, val width: Int = 0, val height: Int = 0, val name: String = "", val bucket: String = "", val bucketId: Long = 0L)

/** One month or year card in the Photos tab: range [from, to) in epoch ms. month is -1 for a year. */
data class GroupInfo(
    val from: Long,
    val to: Long,
    val year: Int,
    val month: Int,
    val count: Int,
    val coverUri: Uri?
)

/** Smart collections shown in the Folders tab and opened as a filtered grid. */
object Scope {
    const val SEP = '\u0001'
    const val FAV = "fav"
    const val SCREENS = "screens"
    const val SELFIES = "selfies"
    const val PEOPLE = "people"
    fun range(from: Long, to: Long) = "range:$from:$to"
    fun wrap(scope: String?, query: String?): String? =
        if (scope == null) query else scope + SEP + (query ?: "")
    fun split(raw: String?): Pair<String?, String?> {
        if (raw == null) return null to null
        val i = raw.indexOf(SEP)
        if (i < 0) return null to raw
        return raw.substring(0, i) to raw.substring(i + 1).ifBlank { null }
    }
}

data class FolderInfo(
    val bucketId: Long,
    val name: String,
    val count: Int,
    val coverUri: Uri?,
    val coverIsVideo: Boolean,
    val bucketIds: List<Long> = listOf(bucketId),
    val scope: String? = null
)

sealed class MediaListItem {
    data class Header(val dayStart: Long, val label: String) : MediaListItem()
    data class PersonHeader(val personId: Long, val name: String?, val thumb: ByteArray?) : MediaListItem()
    data class Entry(val item: MediaItem) : MediaListItem()
}
