package com.temzit.gallery.domain

import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.filter
import androidx.paging.insertSeparators
import androidx.paging.map
import com.temzit.gallery.data.media.MediaFilter
import com.temzit.gallery.data.media.MediaListItem
import com.temzit.gallery.data.media.MediaSort
import com.temzit.gallery.util.dayStart
import com.temzit.gallery.util.formatDay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * Shared grid pager: query/sort/deleted-ids driven media list with optimistic
 * delete filtering and day-header separators (date sorts only). Used by both
 * PhotosViewModel and FolderViewModel.
 */
private data class PagerInput(val q: String, val s: MediaSort, val d: Set<Long>, val favOnly: Boolean)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
fun mediaListPager(
    getMedia: GetMediaUseCase,
    bucketIds: List<Long>?,
    query: MutableStateFlow<String>,
    sort: MutableStateFlow<MediaSort>,
    deletedIds: MutableStateFlow<Set<Long>>,
    favoritesOnly: Boolean,
    mediaFilter: MediaFilter,
    scope: CoroutineScope,
    applyExclusions: Boolean = false,
    favFilter: MutableStateFlow<Boolean>? = null,
    scopeKey: String? = null,
    personOf: Map<Long, Long>? = null,
    personInfo: Map<Long, Pair<String?, ByteArray?>>? = null
): Flow<PagingData<MediaListItem>> =
    combine(query, sort, deletedIds, favFilter ?: MutableStateFlow(false)) { q, s, d, f ->
        PagerInput(q.trim(), s, d, f)
    }
        .debounce(250)
        .flatMapLatest { (q, s, d, favOnly) ->
            getMedia(bucketIds, com.temzit.gallery.data.media.Scope.wrap(scopeKey, q.ifBlank { null }), s, favoritesOnly || favOnly, mediaFilter, applyExclusions)
                .map { paging -> paging.filter { it.id !in d } }
                .map { paging -> paging.map { MediaListItem.Entry(it) as MediaListItem } }
                .map { paging ->
                    if (scopeKey == com.temzit.gallery.data.media.Scope.PEOPLE && personOf != null) {
                        // The people collection lists photos grouped by person, each with a header.
                        paging.insertSeparators { before, after ->
                            val afterItem = (after as? MediaListItem.Entry)?.item ?: return@insertSeparators null
                            val ap = personOf[afterItem.id] ?: return@insertSeparators null
                            val bp = (before as? MediaListItem.Entry)?.item?.let { personOf[it.id] }
                            if (bp == ap) null else {
                                val info = personInfo?.get(ap)
                                MediaListItem.PersonHeader(ap, info?.first, info?.second)
                            }
                        }
                    } else if (s == MediaSort.NAME || s == MediaSort.SIZE) paging
                    else paging.insertSeparators { before, after ->
                        val beforeDay = (before as? MediaListItem.Entry)?.item?.dateTaken?.let(::dayStart)
                        val afterItem = (after as? MediaListItem.Entry)?.item
                            ?: return@insertSeparators null
                        val afterDay = dayStart(afterItem.dateTaken)
                        if (beforeDay == null || beforeDay != afterDay)
                            MediaListItem.Header(afterDay, formatDay(afterItem.dateTaken))
                        else null
                    }
                }
        }
        .cachedIn(scope)
