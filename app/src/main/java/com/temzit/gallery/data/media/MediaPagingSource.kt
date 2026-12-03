package com.temzit.gallery.data.media

import androidx.paging.PagingSource
import androidx.paging.PagingState

/**
 * Pages over a lightweight id snapshot: one cheap projection query up front,
 * then full rows fetched only for the slice being rendered.
 */
class MediaPagingSource(
    private val store: MediaStoreSource,
    private val bucketIds: List<Long>?,
    private val query: String? = null,
    private val sort: MediaSort = MediaSort.DATE_DESC,
    private val favoritesOnly: Boolean = false,
    private val mediaFilter: MediaFilter = MediaFilter.ALL,
    private val excludeBuckets: Set<Long> = emptySet()
) : PagingSource<Int, MediaItem>() {

    private var snapshot: List<IdDate>? = null

    override fun getRefreshKey(state: PagingState<Int, MediaItem>): Int? = null

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, MediaItem> {
        return try {
            val snap = snapshot ?: store.querySnapshot(bucketIds, query, sort, favoritesOnly, mediaFilter, excludeBuckets).also { snapshot = it }
            val from = params.key ?: 0
            if (from >= snap.size) {
                return LoadResult.Page(emptyList(), null, null)
            }
            val to = minOf(from + params.loadSize, snap.size)
            val items = store.queryByIds(snap.subList(from, to).map { it.id })
            LoadResult.Page(
                data = items,
                prevKey = null,
                nextKey = if (to < snap.size) to else null
            )
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            LoadResult.Error(e)
        }
    }
}
