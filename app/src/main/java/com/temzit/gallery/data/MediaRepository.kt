package com.temzit.gallery.data

import android.net.Uri
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.temzit.gallery.data.db.AppDatabase
import com.temzit.gallery.data.db.FolderEntity
import com.temzit.gallery.data.media.FolderInfo
import com.temzit.gallery.data.media.MediaFilter
import com.temzit.gallery.data.media.MediaItem
import com.temzit.gallery.data.media.MediaSort
import com.temzit.gallery.data.media.MediaPagingSource
import com.temzit.gallery.data.media.MediaStoreSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map

@Singleton
class MediaRepository @Inject constructor(
    private val store: MediaStoreSource,
    db: AppDatabase
) {
    private val folderDao = db.folderDao()

    /** Emits when MediaStore reports a change (ContentObserver feeds this). */
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    fun notifyChanged() {
        changes.tryEmit(Unit)
    }

    fun mediaPager(
        bucketIds: List<Long>?,
        query: String? = null,
        sort: MediaSort = MediaSort.DATE_DESC,
        favoritesOnly: Boolean = false,
        mediaFilter: MediaFilter = MediaFilter.ALL
    ): Flow<PagingData<MediaItem>> =
        Pager(PagingConfig(pageSize = 60, prefetchDistance = 30, enablePlaceholders = false)) {
            MediaPagingSource(store, bucketIds, query, sort, favoritesOnly, mediaFilter)
        }.flow

    // Folders with the same display name (e.g. two "media" directories) are
    // merged into one row that spans all of their buckets.
    val folders: Flow<List<FolderInfo>> = folderDao.observeAll().map { list ->
        list.groupBy { it.name.lowercase() }.map { (_, group) ->
            FolderInfo(
                bucketId = group.first().bucketId,
                name = group.first().name,
                count = group.sumOf { it.count },
                coverUri = group.first().coverUri?.let(Uri::parse),
                coverIsVideo = group.first().coverIsVideo,
                bucketIds = group.map { it.bucketId }
            )
        }
    }

    suspend fun refreshFolders() {
        val fresh = store.queryFolders()
        folderDao.clear()
        folderDao.upsertAll(fresh.map {
            FolderEntity(it.bucketId, it.name, it.count, it.coverUri?.toString(), it.coverIsVideo)
        })
    }

    suspend fun delete(uris: List<Uri>): MediaStoreSource.DeleteOutcome {
        val outcome = store.delete(uris)
        if (outcome is MediaStoreSource.DeleteOutcome.Deleted && outcome.count > 0) notifyChanged()
        return outcome
    }

    suspend fun resolvePath(item: MediaItem): String? = store.resolvePath(item)
}
