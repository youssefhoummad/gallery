package com.temzit.gallery.data

import android.net.Uri
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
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
import kotlinx.coroutines.flow.merge

@Singleton
class MediaRepository @Inject constructor(
    private val store: MediaStoreSource,
    private val exclusions: ExclusionStore,
    private val db: AppDatabase
) {
    private val folderDao = db.folderDao()

    /** Emits when MediaStore reports a change (ContentObserver feeds this) or an exclusion changes. */
    private val mediaChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val changes: Flow<Unit> = merge(mediaChanges, exclusions.excluded.map { Unit })

    /** Person grouping for the people collection (photo -> person, person -> name and thumbnail). */
    suspend fun personGrouping(): Pair<Map<Long, Long>, Map<Long, Pair<String?, ByteArray?>>> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try { store.personGrouping() } catch (_: Exception) { emptyMap<Long, Long>() to emptyMap() }
        }

    fun notifyChanged() {
        mediaChanges.tryEmit(Unit)
    }

    fun mediaPager(
        bucketIds: List<Long>?,
        query: String? = null,
        sort: MediaSort = MediaSort.DATE_DESC,
        favoritesOnly: Boolean = false,
        mediaFilter: MediaFilter = MediaFilter.ALL,
        applyExclusions: Boolean = false
    ): Flow<PagingData<MediaItem>> =
        Pager(PagingConfig(pageSize = 60, prefetchDistance = 30, enablePlaceholders = false)) {
            MediaPagingSource(
                store, bucketIds, query, sort, favoritesOnly, mediaFilter,
                if (applyExclusions) exclusions.excluded.value else emptySet()
            )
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

    // Collections never apply the hidden-folders list: hiding a folder only cleans up the Photos grid.
    suspend fun collections(): List<FolderInfo> = store.queryCollections(emptySet())

    /** The exact snapshot the collection screen loads (FolderViewModel -> GetMediaUseCase -> mediaPager). */
    suspend fun collectionSnapshot(scope: String): List<com.temzit.gallery.data.media.IdDate> =
        store.querySnapshot(null, com.temzit.gallery.data.media.Scope.wrap(scope, null), MediaSort.DATE_DESC, false, MediaFilter.ALL, emptySet())

    suspend fun groups(byYear: Boolean) = store.queryGroups(byYear, exclusions.excluded.value)

    suspend fun refreshFolders() {
        val fresh = store.queryFolders()
        // One transaction: the clear-then-write pair used to leave the Folders tab empty
        // (and stay empty until the next refresh) if the process died in between.
        db.withTransaction {
            folderDao.clear()
            folderDao.upsertAll(fresh.map {
                FolderEntity(it.bucketId, it.name, it.count, it.coverUri?.toString(), it.coverIsVideo)
            })
        }
    }

    suspend fun delete(uris: List<Uri>): MediaStoreSource.DeleteOutcome {
        val outcome = store.delete(uris)
        if (outcome is MediaStoreSource.DeleteOutcome.Deleted && outcome.count > 0) notifyChanged()
        return outcome
    }

    suspend fun resolvePath(item: MediaItem): String? = store.resolvePath(item)
}
