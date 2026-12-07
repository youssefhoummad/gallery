package com.temzit.gallery.ui.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.MediaFilter
import com.temzit.gallery.data.media.MediaListItem
import com.temzit.gallery.data.media.MediaSort
import com.temzit.gallery.data.media.MediaItem
import com.temzit.gallery.data.media.MediaStoreSource
import com.temzit.gallery.domain.DeleteMediaUseCase
import com.temzit.gallery.domain.GetMediaUseCase
import com.temzit.gallery.domain.mediaListPager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FolderViewModel @Inject constructor(
    getMedia: GetMediaUseCase,
    private val deleteMedia: DeleteMediaUseCase,
    private val repository: MediaRepository
) : ViewModel() {

    var bucketIds: List<Long>? = null
    var scope: String? = null

    val query = MutableStateFlow("")
    val sort = MutableStateFlow(MediaSort.DATE_DESC)

    val pager: Flow<PagingData<MediaListItem>> by lazy {
        kotlinx.coroutines.flow.flow {
            emit(if (scope == com.temzit.gallery.data.media.Scope.PEOPLE) repository.personGrouping() else null)
        }.flatMapLatest { g ->
            mediaListPager(getMedia, bucketIds, query, sort, deletedIds, false, MediaFilter.ALL, viewModelScope, false, null, scope, g?.first, g?.second)
        }
    }

    private val deletedIds = MutableStateFlow<Set<Long>>(emptySet())

    val changes: Flow<Unit> = repository.changes

    fun notifyChanged() = repository.notifyChanged()

    private val _selection = MutableStateFlow<LinkedHashSet<MediaItem>>(linkedSetOf())
    val selection: kotlinx.coroutines.flow.StateFlow<Set<MediaItem>> = _selection

    fun toggleSelect(item: MediaItem) {
        val set = LinkedHashSet(_selection.value)
        if (!set.remove(item)) set.add(item)
        _selection.value = set
    }

    fun clearSelection() {
        _selection.value = linkedSetOf()
    }

    fun selectedIds(): List<Long> = _selection.value.map { it.id }

    /** Ids currently counted in the screenshots collection (same source as the screen). */
    suspend fun screenshotIds(): Set<Long> =
        repository.collectionSnapshot(com.temzit.gallery.data.media.Scope.SCREENS).map { it.id }.toSet()

    /** Optimistically removes successfully deleted items from the grid. */
    fun markDeleted(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        deletedIds.value = deletedIds.value + ids
        _selection.value = LinkedHashSet(_selection.value.filterNot { it.id in ids })
    }

    suspend fun deleteSelected(): MediaStoreSource.DeleteOutcome =
        deleteMedia(_selection.value.map { it.uri })
}
