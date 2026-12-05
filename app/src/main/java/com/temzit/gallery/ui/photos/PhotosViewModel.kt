package com.temzit.gallery.ui.photos

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.MediaFilter
import com.temzit.gallery.data.media.MediaItem
import com.temzit.gallery.data.media.MediaListItem
import com.temzit.gallery.data.media.MediaSort
import com.temzit.gallery.data.media.MediaStoreSource
import com.temzit.gallery.domain.DeleteMediaUseCase
import com.temzit.gallery.domain.GetMediaUseCase
import com.temzit.gallery.domain.mediaListPager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class PhotosViewModel @Inject constructor(
    savedState: SavedStateHandle,
    getMedia: GetMediaUseCase,
    private val deleteMedia: DeleteMediaUseCase,
    private val repository: MediaRepository
) : ViewModel() {

    private val mode: Int = savedState.get<Int>("mode") ?: 0
    val favoritesOnly: Boolean = mode == 2
    val videosOnly: Boolean = mode == 1
    val mediaFilter = when (mode) {
        1 -> MediaFilter.VIDEOS
        else -> MediaFilter.IMAGES.takeIf { mode == 0 } ?: MediaFilter.ALL
    }

    /** The Photos and Videos tabs hide the user's excluded folders. */
    val applyExclusions: Boolean = mode == 0 || mode == 1

    val isPhotosTab: Boolean = mode == 0

    /** Favorites filter, toggled from the sort button on the Photos tab. */
    val favFilter = MutableStateFlow(false)

    fun effectiveFavoritesOnly(): Boolean = favoritesOnly || favFilter.value

    /** 0 = all (default), 1 = by month, 2 = by year. */
    val groupMode = MutableStateFlow(0)
    private val _groups = MutableStateFlow<List<com.temzit.gallery.data.media.GroupInfo>>(emptyList())
    val groups: StateFlow<List<com.temzit.gallery.data.media.GroupInfo>> = _groups

    fun loadGroups() {
        val mode = groupMode.value
        if (mode == 0) return
        viewModelScope.launch {
            try { _groups.value = repository.groups(mode == 2) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    val query = MutableStateFlow("")
    val sort = MutableStateFlow(MediaSort.DATE_DESC)

    private val deletedIds = MutableStateFlow<Set<Long>>(emptySet())

    val pager: Flow<PagingData<MediaListItem>> =
        mediaListPager(getMedia, null, query, sort, deletedIds, favoritesOnly, mediaFilter, viewModelScope, applyExclusions, favFilter)

    private val _selection = MutableStateFlow<LinkedHashSet<MediaItem>>(linkedSetOf())
    val selection: StateFlow<Set<MediaItem>> = _selection

    val changes: Flow<Unit> = repository.changes

    fun toggleSelect(item: MediaItem) {
        val set = LinkedHashSet(_selection.value)
        if (!set.remove(item)) set.add(item)
        _selection.value = set
    }

    fun clearSelection() {
        _selection.value = linkedSetOf()
    }

    fun selectedIds(): List<Long> = _selection.value.map { it.id }

    /** Optimistically removes successfully deleted items from the grid. */
    fun markDeleted(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        deletedIds.value = deletedIds.value + ids
        _selection.value = LinkedHashSet(_selection.value.filterNot { it.id in ids })
    }

    suspend fun deleteSelected(): MediaStoreSource.DeleteOutcome =
        deleteMedia(_selection.value.map { it.uri })
}
