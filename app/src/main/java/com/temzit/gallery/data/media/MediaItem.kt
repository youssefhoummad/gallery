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

data class IdDate(val id: Long, val dateTaken: Long, val type: MediaType)

data class FolderInfo(
    val bucketId: Long,
    val name: String,
    val count: Int,
    val coverUri: Uri?,
    val coverIsVideo: Boolean,
    val bucketIds: List<Long> = listOf(bucketId)
)

sealed class MediaListItem {
    data class Header(val dayStart: Long, val label: String) : MediaListItem()
    data class Entry(val item: MediaItem) : MediaListItem()
}
