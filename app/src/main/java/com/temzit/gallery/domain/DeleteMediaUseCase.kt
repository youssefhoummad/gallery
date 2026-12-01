package com.temzit.gallery.domain

import android.net.Uri
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.MediaStoreSource
import javax.inject.Inject

class DeleteMediaUseCase @Inject constructor(private val repository: MediaRepository) {
    suspend operator fun invoke(uris: List<Uri>): MediaStoreSource.DeleteOutcome =
        repository.delete(uris)
}
