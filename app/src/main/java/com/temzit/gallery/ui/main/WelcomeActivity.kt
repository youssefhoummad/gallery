package com.temzit.gallery.ui.main

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.temzit.gallery.R

class WelcomeActivity : AppCompatActivity() {
    private lateinit var pager: ViewPager2
    private lateinit var next: MaterialButton
    private lateinit var skip: MaterialButton
    private lateinit var dots: LinearLayout
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun color(attr: Int) = MaterialColors.getColor(this, attr, "Welcome")
    private fun rounded(fill: Int, radius: Int = 28) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat() }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightNavigationBars = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK != android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(color(com.google.android.material.R.attr.colorSurface))
            setPadding(dp(24),dp(16),dp(24),dp(24))
        }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(24)+safe.left,dp(16)+safe.top,dp(24)+safe.right,dp(24)+safe.bottom)
            insets
        }
        root.post { ViewCompat.requestApplyInsets(root) }
        skip = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            id = View.generateViewId(); tag = "intro_skip"; setText(R.string.intro_skip)
            setOnClickListener { finishIntro() }
        }
        root.addView(skip,LinearLayout.LayoutParams(-2,dp(48)).apply { gravity = Gravity.END })
        pager = ViewPager2(this).apply { id = 0x1234001; tag = "intro_pager"; offscreenPageLimit = 1 }
        root.addView(pager,LinearLayout.LayoutParams(-1,0,1f))
        dots = LinearLayout(this).apply { tag = "intro_dots"; gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        root.addView(dots,LinearLayout.LayoutParams(-1,dp(32)))
        next = MaterialButton(this).apply { tag = "intro_next"; setOnClickListener {
            if (pager.currentItem < 2) pager.currentItem += 1 else finishIntro()
        } }
        root.addView(next,LinearLayout.LayoutParams(dp(520).coerceAtMost(resources.displayMetrics.widthPixels-dp(48)),dp(64)))
        pager.adapter = object : RecyclerView.Adapter<Page>() {
            override fun getItemCount() = 3
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): Page {
                val scroll = ScrollView(this@WelcomeActivity).apply { isFillViewport = true; layoutParams = ViewGroup.LayoutParams(-1,-1) }
                return Page(scroll)
            }
            override fun onBindViewHolder(holder: Page, position: Int) { holder.bind(position) }
        }
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) { update(position) }
        })
        pager.setCurrentItem(state?.getInt("page") ?: 0,false)
        update(pager.currentItem)
        root.post { update(pager.currentItem) }
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("page",pager.currentItem); super.onSaveInstanceState(outState) }
    private fun update(page: Int) {
        skip.visibility = if (page == 2) View.INVISIBLE else View.VISIBLE
        next.setText(if (page == 2) R.string.intro_start else R.string.intro_next)
        dots.removeAllViews()
        repeat(3) { index -> dots.addView(View(this).apply {
            background = rounded(color(if (index == page) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOutlineVariant),5)
            contentDescription = "${index+1}/3"
            isSelected = index == page
        },LinearLayout.LayoutParams(dp(if(index==page)24 else 10),dp(10)).apply { marginStart=dp(4);marginEnd=dp(4) }) }
    }
    private fun finishIntro() {
        getSharedPreferences("welcome",MODE_PRIVATE).edit().putBoolean("onboarding_done",true).apply()
        startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }
    inner class Page(private val scroll: ScrollView) : RecyclerView.ViewHolder(scroll) {
        fun bind(position: Int) {
            scroll.removeAllViews()
            val frame = android.widget.FrameLayout(this@WelcomeActivity)
            val content = LinearLayout(this@WelcomeActivity).apply { orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL;setPadding(0,dp(24),0,dp(24)) }
            frame.addView(content,android.widget.FrameLayout.LayoutParams(dp(520).coerceAtMost(resources.displayMetrics.widthPixels-dp(48)),-2,Gravity.CENTER))
            scroll.addView(frame,android.widget.FrameLayout.LayoutParams(-1,-1))
            val tile = android.widget.FrameLayout(this@WelcomeActivity).apply { background = rounded(color(com.google.android.material.R.attr.colorPrimaryContainer)) }
            val image = ImageView(this@WelcomeActivity).apply {
                setImageResource(intArrayOf(R.drawable.ic_photo,R.drawable.ic_search,R.drawable.ic_folder)[position])
                imageTintList=ColorStateList.valueOf(color(com.google.android.material.R.attr.colorOnPrimaryContainer))
            }
            tile.addView(image,android.widget.FrameLayout.LayoutParams(dp(84),dp(84),Gravity.CENTER))
            content.addView(tile,LinearLayout.LayoutParams(dp(160),dp(160)))
            val title=TextView(this@WelcomeActivity).apply {
                setText(intArrayOf(R.string.intro_title_1,R.string.intro_title_2,R.string.intro_title_3)[position]);textSize=32f;gravity=Gravity.CENTER;setTypeface(typeface,Typeface.BOLD)
                setTextColor(color(com.google.android.material.R.attr.colorOnSurface))
            }
            content.addView(title,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(40) })
            val body=TextView(this@WelcomeActivity).apply {
                setText(intArrayOf(R.string.intro_body_1,R.string.intro_body_2,R.string.intro_body_3)[position]);textSize=16f;gravity=Gravity.CENTER
                setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
            }
            content.addView(body,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(16) })
        }
    }
}
