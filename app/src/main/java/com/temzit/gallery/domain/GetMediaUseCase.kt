package com.temzit.gallery.domain

import androidx.paging.PagingData
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.data.media.MediaFilter
import com.temzit.gallery.data.media.MediaItem
import com.temzit.gallery.data.media.MediaSort
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class GetMediaUseCase @Inject constructor(private val repository: MediaRepository) {
    operator fun invoke(
        bucketIds: List<Long>? = null,
        query: String? = null,
        sort: MediaSort = MediaSort.DATE_DESC,
        favoritesOnly: Boolean = false,
        mediaFilter: MediaFilter = MediaFilter.ALL,
        applyExclusions: Boolean = false
    ): Flow<PagingData<MediaItem>> = repository.mediaPager(bucketIds, query, sort, favoritesOnly, mediaFilter, applyExclusions)
}
