package com.temzit.gallery.faces

import java.text.Collator
import java.util.Locale

/** Name order for people, shared by the People screen and the people collection. */
object PeopleSort {
    private val coll: Collator = Collator.getInstance(Locale("ar"))

    /** Alef variants unify, diacritics and tatweel drop, teh marbuta and alef maqsura soften. */
    fun key(name: String): String {
        val sb = StringBuilder(name.length)
        for (ch in name) when (ch) {
            'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
            'ى' -> sb.append('ي')
            'ة' -> sb.append('ه')
            in 'ً'..'ْ', 'ٰ', 'ـ' -> { }
            else -> sb.append(ch)
        }
        return sb.toString()
    }

    /** By name (Arabic-aware), named first, unnamed last, then by photo count. */
    val comparator: Comparator<PersonRow> =
        compareBy<PersonRow, String>(coll) { key(it.name ?: "\uFFFF") }
            .thenByDescending { it.photos }.thenBy { it.id }
}
