package com.temzit.gallery

import com.temzit.gallery.faces.PeopleSort
import com.temzit.gallery.faces.PersonRow
import org.junit.Assert.assertEquals
import org.junit.Test

class PeopleSortTest {
    private fun p(id: Long, name: String?, photos: Int = 1) = PersonRow(id, name, photos, null)

    @Test fun alefVariantsUnify() {
        assertEquals(PeopleSort.key("احمد"), PeopleSort.key("أحمد"))
        assertEquals(PeopleSort.key("احمد"), PeopleSort.key("آحمد"))
        assertEquals(PeopleSort.key("احمد"), PeopleSort.key("إحمد"))
    }

    @Test fun diacriticsAndTatweelDrop() {
        assertEquals(PeopleSort.key("محمد"), PeopleSort.key("مُحَمَّد"))
        assertEquals(PeopleSort.key("محمد"), PeopleSort.key("محــمد"))
        assertEquals(PeopleSort.key("فاطمه"), PeopleSort.key("فاطمة"))
    }

    @Test fun namedFirstUnnamedLast() {
        val named = p(1, "يوسف")
        val anon = p(2, null, photos = 99)
        assertEquals(listOf(named, anon), listOf(anon, named).sortedWith(PeopleSort.comparator))
    }

    @Test fun arabicAlphabeticalOrder() {
        val a = p(1, "آمنة")
        val b = p(2, "بدر")
        val c = p(3, "يوسف")
        assertEquals(listOf(a, b, c), listOf(c, a, b).sortedWith(PeopleSort.comparator))
    }

    @Test fun alefVariantSortsWithPlainAlef() {
        val a1 = p(1, "أمين")
        val a2 = p(2, "اسماعيل")
        val b = p(3, "بدر")
        val sorted = listOf(b, a2, a1).sortedWith(PeopleSort.comparator)
        assertEquals(b, sorted.last())
    }
}
