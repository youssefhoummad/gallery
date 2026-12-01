package com.temzit.gallery.faces.ui

import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.temzit.gallery.R
import com.temzit.gallery.faces.FaceScanner
import com.temzit.gallery.ui.common.AdaptiveGrid
import com.temzit.gallery.util.ThumbnailLoader
import com.temzit.gallery.util.applyBottomInset
import com.temzit.gallery.util.applyTopInset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Photos of one person, with a button to give the group a name. */
class PersonActivity : AppCompatActivity() {
    private var personId = -1L
    private lateinit var title: TextView
    private lateinit var adapter: PhotoAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        personId = intent.getLongExtra(EXTRA_ID, -1L)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dp = resources.displayMetrics.density
        val onSurface = com.google.android.material.color.MaterialColors.getColor(window.decorView, com.google.android.material.R.attr.colorOnSurface)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
        }
        header.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back); setBackgroundResource(android.R.color.transparent)
            imageTintList = android.content.res.ColorStateList.valueOf(onSurface)
            contentDescription = getString(R.string.cancel); setOnClickListener { finish() }
        }, LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()))
        title = TextView(this).apply {
            textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END; textAlignment = View.TEXT_ALIGNMENT_VIEW_START; setTextColor(onSurface)
        }
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.people_rename); setOnClickListener { rename() }
        })
        header.applyTopInset()
        root.addView(header)

        val grid = GridLayoutManager(this, 3)
        adapter = PhotoAdapter { uri ->
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").setClass(this, com.temzit.gallery.ui.viewer.ViewerActivity::class.java))
        }
        val rv = RecyclerView(this).apply { layoutManager = grid; adapter = this@PersonActivity.adapter; clipToPadding = false; applyBottomInset() }
        AdaptiveGrid.bind(rv, grid, { 120 })
        root.addView(rv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() { super.onResume(); load() }

    private fun load() {
        lifecycleScope.launch {
            val (name, uris) = withContext(Dispatchers.IO) {
                val st = FaceScanner.store(applicationContext)
                val base = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                st.person(personId)?.name to st.mediaOf(personId).map { ContentUris.withAppendedId(base, it) }
            }
            title.text = name ?: getString(R.string.people_unnamed)
            adapter.submit(uris)
        }
    }

    private fun rename() {
        val input = EditText(this).apply {
            hint = getString(R.string.people_name_hint); setSingleLine(); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            if (title.text.toString() != getString(R.string.people_unnamed)) setText(title.text)
        }
        val dp = resources.displayMetrics.density
        val box = FrameLayout(this).apply { setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0); addView(input) }
        MaterialAlertDialogBuilder(this).setTitle(R.string.people_rename).setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val n = input.text.toString()
                lifecycleScope.launch { withContext(Dispatchers.IO) { FaceScanner.store(applicationContext).rename(personId, n) }; load() }
            }.setNegativeButton(R.string.cancel, null).show()
    }

    companion object { const val EXTRA_ID = "person_id" }
}

private class PhotoAdapter(private val onClick: (Uri) -> Unit) : RecyclerView.Adapter<PhotoAdapter.VH>() {
    private var items: List<Uri> = emptyList()
    fun submit(l: List<Uri>) { items = l; notifyDataSetChanged() }
    class VH(val img: ImageView) : RecyclerView.ViewHolder(img)
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val dp = parent.resources.displayMetrics.density
        val img = ImageView(parent.context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setPadding((1 * dp).toInt(), (1 * dp).toInt(), (1 * dp).toInt(), (1 * dp).toInt())
        }
        return VH(img)
    }
    private var recycler: RecyclerView? = null
    override fun onAttachedToRecyclerView(rv: RecyclerView) { recycler = rv }
    override fun onBindViewHolder(h: VH, position: Int) {
        val rv = recycler
        if (rv != null && rv.width > 0) {
            val w = rv.width / (rv.layoutManager as GridLayoutManager).spanCount
            h.img.layoutParams = RecyclerView.LayoutParams(w, w)
        }
        ThumbnailLoader.load(h.img, items[position]); h.img.setOnClickListener { onClick(items[position]) }
    }
    override fun getItemCount() = items.size
}
