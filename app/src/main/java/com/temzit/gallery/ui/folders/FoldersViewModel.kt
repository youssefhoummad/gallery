package com.temzit.gallery.ui.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.FolderInfo
import com.temzit.gallery.domain.GetFoldersUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

enum class FolderSort { COUNT_DESC, NAME_ASC }

@HiltViewModel
class FoldersViewModel @Inject constructor(
    private val getFolders: GetFoldersUseCase,
    private val repository: MediaRepository,
    private val exclusions: com.temzit.gallery.data.ExclusionStore,
    private val pinnedStore: com.temzit.gallery.data.PinnedStore
) : ViewModel() {

    private val raw = MutableStateFlow<List<FolderInfo>>(emptyList())
    val query = MutableStateFlow("")
    val sort = MutableStateFlow(FolderSort.COUNT_DESC)

    val collections = MutableStateFlow<List<FolderInfo>>(emptyList())

    val folders: Flow<List<FolderInfo>> = combine(raw, query, sort, pinnedStore.pinned) { list, q, s, pinned ->
        val trimmed = q.trim()
        val filtered = if (trimmed.isEmpty()) list
        else list.filter { it.name.contains(trimmed, ignoreCase = true) }
        val sorted = when (s) {
            FolderSort.COUNT_DESC -> filtered.sortedByDescending { it.count }
            FolderSort.NAME_ASC -> filtered.sortedBy { it.name.lowercase() }
        }
        // Pinned folders first, keeping the chosen order inside each group.
        sorted.sortedByDescending { f -> f.bucketIds.any { it in pinned } }
    }

    val error = MutableStateFlow<Throwable?>(null)

    init {
        viewModelScope.launch {
            getFolders().collect { raw.value = it }
        }
        refresh()
        viewModelScope.launch {
            repository.changes.collect { refresh() }
        }
    }

    fun isExcluded(folder: FolderInfo): Boolean = folder.bucketIds.all { exclusions.isExcluded(it) }

    fun setExcluded(folder: FolderInfo, excluded: Boolean) = exclusions.setExcluded(folder.bucketIds, excluded)

    val pinnedIds: kotlinx.coroutines.flow.StateFlow<Set<Long>> = pinnedStore.pinned

    fun isPinned(folder: FolderInfo): Boolean = folder.bucketIds.any { pinnedStore.isPinned(it) }

    fun setPinned(folder: FolderInfo, pinned: Boolean) = pinnedStore.setPinned(folder.bucketIds, pinned)

    fun refresh() {
        // Collections load on their own: the first selfie scan reads photo metadata and can take a while.
        viewModelScope.launch {
            try { collections.value = repository.collections() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
        viewModelScope.launch {
            try {
                getFolders.refresh()
                error.value = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { error.value = e }
        }
    }
}
