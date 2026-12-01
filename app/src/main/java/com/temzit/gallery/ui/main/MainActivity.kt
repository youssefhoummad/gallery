package com.temzit.gallery.ui.main

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.temzit.gallery.R
import com.temzit.gallery.data.MediaRepository
import com.temzit.gallery.ui.common.SearchBarHost
import com.temzit.gallery.ui.common.SearchToggle
import com.temzit.gallery.ui.folders.FoldersFragment
import com.temzit.gallery.ui.photos.PhotosFragment
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity(), SearchBarHost {

    @Inject lateinit var repository: MediaRepository

    private val photosTag = "photos"
    private val foldersTag = "folders"
    private val videosTag = "videos"
    private var currentTag = photosTag

    private data class Tab(val tag: String, val labelRes: Int, val iconRes: Int, val factory: () -> Fragment)

    private lateinit var tabs: List<Tab>
    private val tabViews = mutableListOf<View>()
    private var pill: View? = null
    private var pillAnimator: ValueAnimator? = null
    private var pillPlaced = false

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            repository.notifyChanged()
        }
    }

    // Gravity.LEFT is deliberate: tabs and the pill are positioned by
    // absolute x inside an LTR-direction row, so start/end gravity would be
    // wrong here.
    @SuppressLint("RtlHardcoded")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!getSharedPreferences("welcome", MODE_PRIVATE).getBoolean("onboarding_done", false)) {
            startActivity(android.content.Intent(this, WelcomeActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars =
            resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK != android.content.res.Configuration.UI_MODE_NIGHT_YES
        val content = findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val safe = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }

        content.post { androidx.core.view.ViewCompat.requestApplyInsets(content) }
        tabs = listOf(
            Tab(photosTag, R.string.nav_photos, R.drawable.ic_photo) {
                PhotosFragment.newInstance(PhotosFragment.MODE_GALLERY)
            },
            Tab(foldersTag, R.string.nav_folders, R.drawable.ic_folder) {
                FoldersFragment.newInstance(false)
            },
            Tab(videosTag, R.string.nav_videos, R.drawable.ic_video) {
                PhotosFragment.newInstance(PhotosFragment.MODE_VIDEOS)
            }
        )

        val tabRow = findViewById<android.widget.FrameLayout>(R.id.tab_row)
        val inflater = LayoutInflater.from(this)
        // The sliding highlight pill lives behind the tabs and is animated
        // between their measured bounds (see movePill).
        val pillView = View(this)
        pillView.background =
            androidx.core.content.ContextCompat.getDrawable(this, R.drawable.bg_tab_active)
        tabRow.addView(
            pillView, 0,
            android.widget.FrameLayout.LayoutParams(0, 0).apply {
                gravity = android.view.Gravity.LEFT or android.view.Gravity.TOP
            }
        )
        pill = pillView
        tabs.forEachIndexed { index, tab ->
            val view = inflater.inflate(R.layout.item_bottom_tab, tabRow, false)
            view.findViewById<TextView>(R.id.tab_label).setText(tab.labelRes)
            view.findViewById<ImageView>(R.id.tab_icon).setImageResource(tab.iconRes)
            view.setOnClickListener { show(tab.tag, tab.factory) }
            view.isClickable = true
            view.isFocusable = true
            // Each tab wraps its content, so it can never be clipped; the
            // equal-gap layout in positionTabs() places the boxes.
            val lp = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
            lp.gravity = android.view.Gravity.LEFT or android.view.Gravity.CENTER_VERTICAL
            tabRow.addView(view, lp)
            tabViews.add(view)
        }

        tabRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionTabs() }
        if (savedInstanceState == null) {
            show(photosTag) { PhotosFragment.newInstance(PhotosFragment.MODE_GALLERY) }
        } else {
            supportFragmentManager.fragments.firstOrNull { !it.isHidden }?.tag?.let { currentTag = it }
            updateTabs()
        }
        findViewById<android.widget.ImageButton>(R.id.btn_search_main).setOnClickListener {
            (supportFragmentManager.findFragmentByTag(currentTag) as? SearchToggle)?.toggleSearchUi()
        }

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val frag = supportFragmentManager.findFragmentByTag(currentTag) as? SearchToggle
                if (frag != null && frag.isSearchOpen()) {
                    frag.toggleSearchUi()
                    return
                }
                val photosFrag = supportFragmentManager.findFragmentByTag(currentTag) as? PhotosFragment
                if (photosFrag != null && photosFrag.hasSelection()) {
                    photosFrag.cancelSelection()
                    return
                }
                if (currentTag != photosTag) {
                    show(photosTag) { PhotosFragment.newInstance(PhotosFragment.MODE_GALLERY) }
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    private fun show(tag: String, factory: () -> Fragment) {
        if (tag != currentTag) {
            (supportFragmentManager.findFragmentByTag(currentTag) as? PhotosFragment)?.cancelSelection()
        }
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        tx.setCustomAnimations(R.anim.fade_in_fast, R.anim.fade_out_fast)
        fm.fragments.forEach { tx.hide(it) }
        val existing = fm.findFragmentByTag(tag)
        if (existing != null) tx.show(existing) else tx.add(R.id.fragment_container, factory(), tag)
        tx.commit()
        currentTag = tag
        updateTabs()
    }

    // Equal-gap layout. Each tab's box is its content (label, or label+icon
    // when active) plus the 12dp inner padding - the box is exactly where the
    // pill would be. Videos' box left edge and Photos' box right edge sit at
    // the row's padded edges (10dp from the card edge, matching the pill's
    // 10dp top/bottom gap: 40dp pill in a 60dp card). Inactive labels keep
    // the text position they'd have inside their pill (box edge + 12dp).
    // Folders is placed so the two remaining gaps are equal:
    //   g = (paddedWidth - photosBox - foldersBox - videosBox) / 2
    private fun positionTabs() {
        val row = findViewById<android.widget.FrameLayout>(R.id.tab_row) ?: return
        val w = row.width - row.paddingLeft - row.paddingRight
        if (w <= 0 || tabViews.size != 3) return
        val rail = resources.getBoolean(R.bool.navigation_rail)
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        var cursor = row.paddingLeft.toFloat()
        val widths = tabViews.sumOf { it.width }
        val gap = ((w - widths) / 2f).coerceAtLeast(0f)
        val ordered = if (rtl && !rail) tabViews.reversed() else tabViews
        ordered.forEachIndexed { index, tab ->
            if (rail) {
                val lp = tab.layoutParams as android.widget.FrameLayout.LayoutParams
                val desiredGravity = android.view.Gravity.TOP or android.view.Gravity.LEFT
                val desiredHeight = (80 * resources.displayMetrics.density).toInt()
                if (lp.gravity != desiredGravity || lp.height != desiredHeight) {
                    lp.gravity = desiredGravity
                    lp.height = desiredHeight
                    tab.layoutParams = lp
                }
                tab.x = (row.width - tab.width) / 2f
                tab.y = index * (row.height / 3f)
            } else {
                tab.x = cursor
                cursor += tab.width + gap
            }
        }
        // Keep the pill glued to the active tab on layout changes (rotation,
        // font scale) when no slide animation is running.
        if (pillPlaced && pillAnimator?.isRunning != true) {
            activePillRect()?.let { applyPillRect(it[0], it[1], it[2].toInt(), it[3].toInt()) }
        }
    }

    private fun activePillRect(): FloatArray? {
        val idx = tabs.indexOfFirst { it.tag == currentTag }
        val v = tabViews.getOrNull(idx) ?: return null
        val c = v.findViewById<View>(R.id.tab_content)
        if (v.width == 0 || c.width == 0) return null
        return floatArrayOf(v.x + c.left, (v.top + c.top).toFloat(), c.width.toFloat(), c.height.toFloat())
    }

    private fun applyPillRect(l: Float, t: Float, w: Int, h: Int) {
        val p = pill ?: return
        val lp = p.layoutParams as android.widget.FrameLayout.LayoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            p.layoutParams = lp
        }
        p.x = l
        p.y = t
    }

    // Slides the highlight pill from its current rect to the active tab's
    // measured bounds, resizing as it goes. First placement is instant.
    private fun movePill(animate: Boolean) {
        val row = findViewById<android.widget.FrameLayout>(R.id.tab_row) ?: return
        val r = activePillRect()
        if (r == null) {
            row.post { movePill(animate) }
            return
        }
        pillAnimator?.cancel()
        val p = pill ?: return
        if (!animate || !pillPlaced || p.width == 0) {
            applyPillRect(r[0], r[1], r[2].toInt(), r[3].toInt())
            pillPlaced = true
            return
        }
        val sl = p.x
        val st = p.y
        val sw = p.width.toFloat()
        val sh = p.height.toFloat()
        pillAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 225
            interpolator = android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                applyPillRect(
                    sl + (r[0] - sl) * f,
                    st + (r[1] - st) * f,
                    (sw + (r[2] - sw) * f).toInt(),
                    (sh + (r[3] - sh) * f).toInt()
                )
            }
            start()
        }
    }

    private fun updateTabs() {
        val activeColor = androidx.core.content.ContextCompat.getColor(this, R.color.tab_text_active)
        val inactiveColor = androidx.core.content.ContextCompat.getColor(this, R.color.tab_text_inactive)
        tabs.forEachIndexed { index, tab ->
            val view = tabViews[index]
            val label = view.findViewById<TextView>(R.id.tab_label)
            val icon = view.findViewById<ImageView>(R.id.tab_icon)
            // The pill is a separate view sliding behind the tabs; tab
            // content backgrounds stay clear. Icon and colors switch
            // instantly; only the pill animates.
            view.findViewById<View>(R.id.tab_content).background = null
            if (tab.tag == currentTag) {
                icon.visibility = View.VISIBLE
                icon.imageTintList = ColorStateList.valueOf(activeColor)
                label.setTextColor(activeColor)
            } else {
                icon.visibility = View.GONE
                label.setTextColor(inactiveColor)
            }
        }
        findViewById<android.widget.FrameLayout>(R.id.tab_row).post {
            positionTabs()
            movePill(animate = pillPlaced)
        }
    }


    override fun setNavBarVisible(visible: Boolean) {
        findViewById<View>(R.id.bottom_bar_row).visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        contentResolver.registerContentObserver(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer)
        contentResolver.registerContentObserver(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer)
        repository.notifyChanged()
        contentResolver.registerContentObserver(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer
        )
    }

    override fun onStop() {
        if (getSharedPreferences("welcome", MODE_PRIVATE).getBoolean("onboarding_done", false)) contentResolver.unregisterContentObserver(observer)
        super.onStop()
    }
}
