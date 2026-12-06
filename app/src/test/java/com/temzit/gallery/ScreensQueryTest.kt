package com.temzit.gallery

import com.temzit.gallery.data.media.ScreenshotDetector
import com.temzit.gallery.data.media.ScreensQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreensQueryTest {
    // The regression this guards: on some phones (MIUI) a selection with width/height makes
    // MediaProvider throw or return nothing, and the collection went silently empty. The
    // name/folder/manual base must therefore be a self-contained query with no size columns.

    @Test fun baseMatchesNamesAndFolderWithoutSizeColumns() {
        val s = ScreensQuery.base(emptySet())
        assertTrue(s.contains("_display_name LIKE '%creenshot%'"))
        assertTrue(s.contains("_display_name LIKE '%screen_shot%'"))
        assertTrue(s.contains("_display_name LIKE '%screencap%'"))
        assertTrue(s.contains("_display_name LIKE '%لقطة%'"))
        assertTrue(s.contains("bucket_display_name LIKE '%creenshot%'"))
        assertFalse(s.contains("width"))
        assertFalse(s.contains("height"))
        assertEquals(s.count { it == '(' }, s.count { it == ')' })
    }

    @Test fun baseIncludesManualIdsCappedAt2000() {
        val s = ScreensQuery.base((1L..3000L).toSet())
        assertTrue(s.contains("_id IN ("))
        assertTrue(s.contains(",2000)"))
        assertFalse(s.contains("2001"))
        assertEquals(s.count { it == '(' }, s.count { it == ')' })
    }

    @Test fun dimsClauseIsBalancedWithMatchingArgs() {
        val (sel, args) = ScreensQuery.dims(listOf(1080 to 2400, 1200 to 2670))!!
        assertEquals(sel.count { it == '?' }, args.size)
        assertEquals(8, args.size)
        assertEquals(listOf("1080", "2400", "2400", "1080", "1200", "2670", "2670", "1200"), args)
        assertEquals(sel.count { it == '(' }, sel.count { it == ')' })
        assertTrue(sel.contains("width = ?"))
    }

    @Test fun noDimsWithoutScreenSize() = assertNull(ScreensQuery.dims(emptyList()))

    @Test fun nameRuleCatchesCommonShapes() {
        assertTrue(ScreenshotDetector.nameMatches("Screenshot_20261206-120000.png", "Screenshots"))
        assertTrue(ScreenshotDetector.nameMatches("screencap-1.png", "Download"))
        assertTrue(ScreenshotDetector.nameMatches("لقطة شاشة.png", "Pictures"))
        assertTrue(ScreenshotDetector.nameMatches("IMG_1001.png", "Screenshots"))
        assertFalse(ScreenshotDetector.nameMatches("IMG_1001.jpg", "Camera"))
    }
}
