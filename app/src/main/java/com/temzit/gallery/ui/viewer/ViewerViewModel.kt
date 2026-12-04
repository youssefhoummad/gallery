package com.temzit.gallery.ui.viewer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.IdDate
import com.temzit.gallery.data.media.MediaFilter
import com.temzit.gallery.data.media.MediaItem
import com.temzit.gallery.data.media.MediaSort
import com.temzit.gallery.data.media.MediaStoreSource
import com.temzit.gallery.domain.DeleteMediaUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class ViewerViewModel @Inject constructor(
    private val store: MediaStoreSource,
    private val deleteMedia: DeleteMediaUseCase,
    private val repository: MediaRepository,
    private val exclusions: com.temzit.gallery.data.ExclusionStore
) : ViewModel() {

    data class State(val ids: List<IdDate>, val startIndex: Int)

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state

    private val cache = HashMap<Int, MediaItem>()
    private var initialized = false

    fun init(bucketIds: List<Long>?, startId: Long, query: String?, sort: MediaSort, favoritesOnly: Boolean, mediaFilter: MediaFilter = MediaFilter.ALL, applyExclusions: Boolean = false) {
        if (initialized) return
        initialized = true
        viewModelScope.launch {
            val excluded = if (applyExclusions) exclusions.excluded.value else emptySet()
            val ids = store.querySnapshot(bucketIds, query, sort, favoritesOnly, mediaFilter, excluded)
            val start = ids.indexOfFirst { it.id == startId }.coerceAtLeast(0)
            _state.value = State(ids, start)
        }
    }

    /**
     * Opens a single item handed in from another app. If it resolves to a
     * MediaStore row, the surrounding folder becomes the swipe list with the
     * item at its position; otherwise the viewer shows just that item.
     */
    fun initExternalUri(uri: android.net.Uri, typeHint: String?) {
        if (initialized) return
        initialized = true
        viewModelScope.launch {
            val item = store.resolveExternal(uri, typeHint)
            if (item == null) {
                _state.value = State(emptyList(), 0)
                return@launch
            }
            if (item.bucketId >= 0) {
                val filter = if (item.type == com.temzit.gallery.data.media.MediaType.VIDEO)
                    MediaFilter.VIDEOS else MediaFilter.IMAGES
                val ids = store.querySnapshot(listOf(item.bucketId), null, MediaSort.DATE_DESC, false, filter)
                val index = ids.indexOfFirst { it.id == item.id }
                if (index >= 0) {
                    cache[index] = item
                    _state.value = State(ids, index)
                    return@launch
                }
            }
            cache[0] = item
            _state.value = State(listOf(IdDate(item.id, item.dateTaken, item.type)), 0)
        }
    }

    fun peek(pos: Int): MediaItem? = cache[pos]

    suspend fun itemAt(pos: Int): MediaItem? {
        cache[pos]?.let { return it }
        val ids = _state.value?.ids ?: return null
        if (pos !in ids.indices) return null
        val from = maxOf(0, pos - 6)
        val to = minOf(ids.size, pos + 7)
        val missing = (from until to).filter { !cache.containsKey(it) }
        if (missing.isNotEmpty()) {
            val items = store.queryByIds(missing.map { ids[it].id })
            val byId = items.associateBy { it.id }
            missing.forEach { i -> byId[ids[i].id]?.let { cache[i] = it } }
        }
        return cache[pos]
    }

    fun removeAt(pos: Int) {
        val st = _state.value ?: return
        if (pos !in st.ids.indices) return
        repository.notifyChanged()
        val newIds = st.ids.toMutableList().apply { removeAt(pos) }
        cache.clear()
        _state.value = State(newIds, minOf(pos, maxOf(0, newIds.size - 1)))
    }

    suspend fun delete(item: MediaItem): MediaStoreSource.DeleteOutcome =
        deleteMedia(listOf(item.uri))

    suspend fun editMedia(item: MediaItem, newName: String?, newDateTaken: Long?) =
        store.editMedia(item.uri, newName, newDateTaken)

    fun notifyChanged() = repository.notifyChanged()

    suspend fun setFavorite(item: MediaItem, favorite: Boolean) =
        store.setFavorite(item.uri, favorite)

    suspend fun performSetFavorite(item: MediaItem, favorite: Boolean) =
        store.performSetFavorite(item.uri, favorite)

    fun patchFavorite(pos: Int, favorite: Boolean) {
        cache[pos]?.let { cache[pos] = it.copy(isFavorite = favorite) }
    }

    suspend fun performEdit(item: MediaItem, newName: String?, newDateTaken: Long?) =
        store.performEdit(item.uri, newName, newDateTaken)

    fun patchCache(pos: Int, newName: String?, newDateTaken: Long?) {
        cache[pos]?.let {
            cache[pos] = it.copy(
                displayName = newName ?: it.displayName,
                dateTaken = newDateTaken ?: it.dateTaken
            )
        }
    }

    suspend fun pathFor(item: MediaItem): String? = store.resolvePath(item)
}
