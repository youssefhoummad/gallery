package com.temzit.gallery.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Folders pinned to the top of the Folders tab, by MediaStore bucket id. */
@Singleton
class PinnedStore @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences("pinned_folders", Context.MODE_PRIVATE)

    private val _pinned = MutableStateFlow(load())
    val pinned: StateFlow<Set<Long>> = _pinned

    private fun load(): Set<Long> =
        prefs.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun isPinned(bucketId: Long): Boolean = bucketId in _pinned.value

    fun setPinned(bucketIds: Collection<Long>, pinned: Boolean) {
        val next = if (pinned) _pinned.value + bucketIds else _pinned.value - bucketIds.toSet()
        if (next == _pinned.value) return
        prefs.edit().putStringSet(KEY, next.map { it.toString() }.toSet()).apply()
        _pinned.value = next
    }

    private companion object {
        const val KEY = "buckets"
    }
}
