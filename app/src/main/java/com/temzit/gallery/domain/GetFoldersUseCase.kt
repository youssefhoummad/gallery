package com.temzit.gallery.domain

import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.FolderInfo
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class GetFoldersUseCase @Inject constructor(private val repository: MediaRepository) {
    operator fun invoke(): Flow<List<FolderInfo>> = repository.folders
    suspend fun refresh() = repository.refreshFolders()
}
