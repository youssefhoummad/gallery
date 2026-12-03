package com.temzit.gallery.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Folders the user hid from the Photos tab, stored as MediaStore bucket ids.
 * The Folders tab still shows them; only the Photos grid (and its viewer)
 * filters them out.
 */
@Singleton
class ExclusionStore @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("excluded_folders", Context.MODE_PRIVATE)

    private val _excluded = MutableStateFlow(load())
    val excluded: StateFlow<Set<Long>> = _excluded

    private fun load(): Set<Long> =
        prefs.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun isExcluded(bucketId: Long): Boolean = bucketId in _excluded.value

    fun setExcluded(bucketIds: Collection<Long>, excluded: Boolean) {
        val next = if (excluded) _excluded.value + bucketIds else _excluded.value - bucketIds.toSet()
        if (next == _excluded.value) return
        prefs.edit().putStringSet(KEY, next.map { it.toString() }.toSet()).apply()
        _excluded.value = next
    }

    private companion object {
        const val KEY = "buckets"
    }
}
