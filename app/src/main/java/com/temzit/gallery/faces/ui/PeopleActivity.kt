package com.temzit.gallery.faces.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.temzit.gallery.R
import com.temzit.gallery.faces.FaceScanner
import com.temzit.gallery.faces.PersonRow
import com.temzit.gallery.ui.common.AdaptiveGrid
import com.temzit.gallery.util.applyBottomInset
import com.temzit.gallery.util.applyTopInset
import com.temzit.gallery.util.toWesternDigits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** People: groups of faces found on this device, named by the user. */
class PeopleActivity : AppCompatActivity() {
    private lateinit var adapter: PeopleAdapter
    private lateinit var status: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
        }
        header.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            setBackgroundResource(android.R.color.transparent)
            imageTintList = android.content.res.ColorStateList.valueOf(com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
            contentDescription = getString(R.string.cancel)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()))
        header.addView(TextView(this).apply {
            setText(R.string.people_title); textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setTextColor(com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.applyTopInset()
        root.addView(header)

        status = TextView(this).apply {
            textSize = 13f; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setPadding((16 * dp).toInt(), 0, (16 * dp).toInt(), (4 * dp).toInt())
            setTextColor(resources.getColor(R.color.tab_text_inactive, theme))
        }
        root.addView(status)
        progress = LinearProgressIndicator(this).apply { max = 1000; visibility = View.GONE }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = (16 * dp).toInt(); marginEnd = (16 * dp).toInt(); bottomMargin = (6 * dp).toInt()
        })

        val frame = android.widget.FrameLayout(this)
        val grid = GridLayoutManager(this, 3)
        adapter = PeopleAdapter { p -> startActivity(Intent(this, PersonActivity::class.java).putExtra(PersonActivity.EXTRA_ID, p.id)) }
        val rv = RecyclerView(this).apply {
            layoutManager = grid; adapter = this@PeopleActivity.adapter; clipToPadding = false
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            applyBottomInset()
        }
        AdaptiveGrid.bind(rv, grid, { 110 })
        frame.addView(rv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        empty = TextView(this).apply { textSize = 16f; gravity = Gravity.CENTER; visibility = View.GONE }
        frame.addView(empty, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            marginStart = (24 * dp).toInt(); marginEnd = (24 * dp).toInt()
        })
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        FaceScanner.enable(this)
        lifecycleScope.launch {
            FaceScanner.state.collect { s ->
                val running = s.running && s.total > 0 && s.done < s.total
                progress.visibility = if (running) View.VISIBLE else View.GONE
                progress.progress = if (s.total > 0) (s.done * 1000L / s.total).toInt() else 0
                status.text = when {
                    s.failed -> getString(R.string.people_failed)
                    running -> getString(R.string.people_scanning, s.done, s.total).toWesternDigits()
                    else -> ""
                }
                status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
                reload()
            }
        }
    }

    override fun onResume() { super.onResume(); reload() }

    private fun reload() {
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { FaceScanner.store(applicationContext).people() }
            adapter.submit(list)
            val scanning = FaceScanner.state.value.running
            empty.text = getString(if (scanning) R.string.people_empty_scanning else R.string.people_empty)
            empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        }
    }
}

class PeopleAdapter(private val onClick: (PersonRow) -> Unit) : RecyclerView.Adapter<PeopleAdapter.VH>() {
    private var items: List<PersonRow> = emptyList()
    fun submit(l: List<PersonRow>) { items = l; notifyDataSetChanged() }
    class VH(val root: LinearLayout, val face: ImageView, val name: TextView, val count: TextView) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val c = parent.context; val dp = c.resources.displayMetrics.density
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding((4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt())
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val face = ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) } }
            clipToOutline = true
        }
        col.addView(face, LinearLayout.LayoutParams((84 * dp).toInt(), (84 * dp).toInt()))
        val name = TextView(c).apply {
            textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
        }
        col.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * dp).toInt() })
        val count = TextView(c).apply { textSize = 12f; gravity = Gravity.CENTER; setTextColor(c.resources.getColor(R.color.tab_text_inactive, c.theme)) }
        col.addView(count, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return VH(col, face, name, count)
    }

    override fun onBindViewHolder(h: VH, position: Int) {
        val p = items[position]; val c = h.root.context
        p.thumb?.let { h.face.setImageBitmap(BitmapFactory.decodeByteArray(it, 0, it.size)) }
        h.name.text = p.name ?: c.getString(R.string.people_unnamed)
        h.name.alpha = if (p.name == null) 0.6f else 1f
        h.count.text = c.getString(R.string.people_photos, p.photos).toWesternDigits()
        h.root.setOnClickListener { onClick(p) }
    }

    override fun getItemCount() = items.size
}
