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
    private val exclusions: com.temzit.gallery.data.ExclusionStore
) : ViewModel() {

    private val raw = MutableStateFlow<List<FolderInfo>>(emptyList())
    val query = MutableStateFlow("")
    val sort = MutableStateFlow(FolderSort.COUNT_DESC)

    val folders: Flow<List<FolderInfo>> = combine(raw, query, sort) { list, q, s ->
        val trimmed = q.trim()
        val filtered = if (trimmed.isEmpty()) list
        else list.filter { it.name.contains(trimmed, ignoreCase = true) }
        when (s) {
            FolderSort.COUNT_DESC -> filtered.sortedByDescending { it.count }
            FolderSort.NAME_ASC -> filtered.sortedBy { it.name.lowercase() }
        }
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

    fun refresh() {
        viewModelScope.launch {
            try {
                getFolders.refresh()
                error.value = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { error.value = e }
        }
    }
}
