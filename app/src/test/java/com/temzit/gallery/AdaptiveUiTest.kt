package com.temzit.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.temzit.gallery.ui.main.MainActivity
import com.temzit.gallery.ui.common.AdaptiveGrid
import com.temzit.gallery.util.formatDay
import com.temzit.gallery.util.formatSize
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = App::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdaptiveUiTest {
    @Test fun introEnglishPhone() = intro("en",393,851)
    @Test fun introArabicPhone() = intro("ar",393,851)
    @Test fun introEnglishTablet() = intro("en",1280,800)
    @Test fun introArabicTablet() = intro("ar",800,1280)
    @Test fun firstLaunchRoutesOnlyOnce() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("welcome",0).edit().clear().commit()
        val first = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertTrue(first.get().isFinishing)
        assertEquals(com.temzit.gallery.ui.main.WelcomeActivity::class.java.name,shadowOf(first.get()).nextStartedActivity.component!!.className)
        first.pause().stop().destroy()
        app.getSharedPreferences("welcome",0).edit().putBoolean("onboarding_done",true).commit()
        val second = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertFalse(second.get().isFinishing)
        second.pause().stop().destroy()
    }
    private fun intro(lang: String, width: Int,height: Int) {
        RuntimeEnvironment.setQualifiers("$lang-sw${minOf(width,height)}dp-w${width}dp-h${height}dp-mdpi")
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
        val app=RuntimeEnvironment.getApplication()
        app.getSharedPreferences("welcome",0).edit().clear().commit()
        File("build/ui-test-screenshots").mkdirs()
        val controller=Robolectric.buildActivity(com.temzit.gallery.ui.main.WelcomeActivity::class.java).setup()
        val activity=controller.get()
        val root=activity.window.decorView
        fun render(page: Int) {
            shadowOf(Looper.getMainLooper()).idle()
            repeat(4) { root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));root.layout(0,0,width,height);shadowOf(Looper.getMainLooper()).idle() }
            val dots = root.findViewWithTag<android.widget.LinearLayout>("intro_dots")
            assertEquals(3,dots.childCount)
            assertTrue("Dots not measured", dots.getChildAt(0).width > 0)
            val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            File("build/ui-test-screenshots/intro-$lang-${width}x$height-$page.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
        render(0)
        assertFalse(app.getSharedPreferences("welcome",0).getBoolean("onboarding_done",false))
        val pager=root.findViewWithTag<androidx.viewpager2.widget.ViewPager2>("intro_pager")
        pager.setCurrentItem(1,false);render(1)
        assertEquals(1,pager.currentItem)
        pager.setCurrentItem(2,false);render(2)
        assertEquals(View.INVISIBLE,root.findViewWithTag<View>("intro_skip").visibility)
        root.findViewWithTag<View>("intro_next").performClick()
        assertTrue(app.getSharedPreferences("welcome",0).getBoolean("onboarding_done",false))
        assertTrue(activity.isFinishing)
        controller.pause().stop().destroy()
    }
    @Test fun responsiveColumnBoundaries() {
        assertEquals(3, AdaptiveGrid.columns(360f))
        assertEquals(6, AdaptiveGrid.columns(800f))
        assertEquals(10, AdaptiveGrid.columns(1280f))
        assertEquals(2, AdaptiveGrid.columns(200f))
        assertEquals(12, AdaptiveGrid.columns(3000f))
    }
    @Test fun localizedDatesAndUnits() {
        assertEquals("Today", formatDay(System.currentTimeMillis(), Locale.ENGLISH))
        assertEquals("اليوم", formatDay(System.currentTimeMillis(), Locale("ar")))
        assertEquals("1.0 KB", formatSize(1024, Locale.ENGLISH))
        assertEquals("1.0 ك.ب", formatSize(1024, Locale("ar")))
        assertEquals("0 B", formatSize(-1, Locale.ENGLISH))
    }
    @Test fun localizedSearchDates() {
        assertEquals(com.temzit.gallery.data.media.DateQuery.parse("يناير 2025"), com.temzit.gallery.data.media.DateQuery.parse("January 2025"))
        assertEquals(com.temzit.gallery.data.media.DateQuery.parse("01/2025"), com.temzit.gallery.data.media.DateQuery.parse("January 2025"))
        assertNull(com.temzit.gallery.data.media.DateQuery.parse("holiday photo"))
    }
    @Test fun translationKeyParity() {
        val root = File("src/main/res")
        fun keys(path: String): Set<String> {
            val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(root,path))
            val nodes = doc.getElementsByTagName("string")
            return (0 until nodes.length).map { nodes.item(it).attributes.getNamedItem("name").nodeValue }.toSet()
        }
        assertEquals(keys("values/strings.xml"), keys("values-en/strings.xml"))
    }
    @Test fun englishPhone() = screen("en", 393, 851, false)
    @Test fun arabicPhone() = screen("ar", 393, 851, false)
    @Test fun englishTablet() = screen("en", 1280, 800, true)
    @Test fun arabicTablet() = screen("ar", 1280, 800, true)
    @Test fun arabicTabletPortrait() = screen("ar", 800, 1280, true)
    @Test fun englishTabletPortrait() = screen("en", 800, 1280, true)
    private fun screen(language: String, width: Int, height: Int, tablet: Boolean) {
        RuntimeEnvironment.setQualifiers("$language-r${if(language == "ar") "MA" else "US"}-sw${minOf(width,height)}dp-w${width}dp-h${height}dp-mdpi")
        Locale.setDefault(Locale(language))
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language))
        RuntimeEnvironment.getApplication().getSharedPreferences("welcome",0).edit().putBoolean("onboarding_done",true).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0,0,width,height)
        shadowOf(Looper.getMainLooper()).idle()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0,0,width,height)
        assertEquals(if (language == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR, root.layoutDirection)
        assertEquals(tablet, activity.resources.getBoolean(R.bool.navigation_rail))
        assertEquals(if (language == "ar") "الصور" else "Photos", activity.getString(R.string.nav_photos))
        val nav = activity.findViewById<View>(R.id.bottom_bar_row)
        assertTrue(nav.width > 0 && nav.height > 0)
        assertTrue(nav.width <= width)
        assertEquals(if (tablet) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)
        val tabRow = activity.findViewById<android.widget.FrameLayout>(R.id.tab_row)
        for (i in 1 until tabRow.childCount) {
            val tab = tabRow.getChildAt(i)
            assertTrue("Tab outside nav: $language ${width}x$height", tab.x >= 0 && tab.y >= 0 && tab.x + tab.width <= tabRow.width + 1 && tab.y + tab.height <= tabRow.height + 1)
        }
        val canvasBitmap = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(canvasBitmap))
        val dir = File("build/ui-test-screenshots").apply { mkdirs() }
        File(dir,"$language-${width}x$height.png").outputStream().use { canvasBitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        val photos = activity.supportFragmentManager.findFragmentByTag("photos")!!
        val rv = photos.requireView().findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recycler)
        val testAdapter = com.temzit.gallery.ui.photos.PhotosAdapter({}, {})
        val grid = rv.layoutManager as androidx.recyclerview.widget.GridLayoutManager
        testAdapter.spanCount = grid.spanCount
        grid.spanSizeLookup = object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (testAdapter.getItemViewType(position) == 0) grid.spanCount else 1
        }
        rv.adapter = testAdapter
        val fixtures = mutableListOf<com.temzit.gallery.data.media.MediaListItem>()
        fixtures.add(com.temzit.gallery.data.media.MediaListItem.Header(System.currentTimeMillis(), ""))
        repeat(24) { index ->
            val image = Bitmap.createBitmap(160,160,Bitmap.Config.ARGB_8888)
            image.eraseColor(android.graphics.Color.HSVToColor(floatArrayOf(index * 15f,0.35f,0.85f)))
            val file = File(activity.cacheDir,"fixture-$index.png")
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            fixtures.add(com.temzit.gallery.data.media.MediaListItem.Entry(com.temzit.gallery.data.media.MediaItem(index.toLong(),android.net.Uri.fromFile(file),System.currentTimeMillis(),com.temzit.gallery.data.media.MediaType.IMAGE,0L,1L,"Pictures","Photo $index",1000L,160,160,"image/png")))
        }
        testAdapter.submitData(activity.lifecycle, androidx.paging.PagingData.from(fixtures))
        shadowOf(Looper.getMainLooper()).idle()
        photos.requireView().findViewById<View>(R.id.empty_view).visibility = View.GONE
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0,0,width,height)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Fixture grid not rendered", rv.childCount > 0)
        assertTrue(grid.spanCount >= if (tablet) 5 else 2)
        val gridBitmap = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(gridBitmap))
        File(dir,"grid-$language-${width}x$height.png").outputStream().use { gridBitmap.compress(Bitmap.CompressFormat.PNG,100,it) }

        activity.findViewById<View>(R.id.btn_search_main).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(View.VISIBLE, photos.requireView().findViewById<View>(R.id.search_pill).visibility)
        assertEquals(if (language == "ar") "بحث بالاسم…" else "Search by name…", photos.requireView().findViewById<android.widget.EditText>(R.id.search_input).hint.toString())
        (photos as com.temzit.gallery.ui.common.SearchToggle).toggleSearchUi()
        shadowOf(Looper.getMainLooper()).idle()
        tabRow.getChildAt(2).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        activity.supportFragmentManager.executePendingTransactions()
        assertFalse(activity.supportFragmentManager.findFragmentByTag("folders")!!.isHidden)
        tabRow.getChildAt(3).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        activity.supportFragmentManager.executePendingTransactions()
        assertFalse(activity.supportFragmentManager.findFragmentByTag("videos")!!.isHidden)
        controller.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(controller.get().supportFragmentManager.findFragmentByTag("videos")!!.isHidden)
        controller.pause().stop().destroy()
    }
}
