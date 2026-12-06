package com.temzit.gallery.ui.folders

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.data.media.FolderInfo
import com.temzit.gallery.data.media.Scope
import com.temzit.gallery.util.ThumbnailLoader

/** One full-width item above the folders: the smart collections side by side in a single row. */
class CollectionsAdapter(private val onClick: (FolderInfo) -> Unit) :
    RecyclerView.Adapter<CollectionsAdapter.Holder>() {

    var items: List<FolderInfo> = emptyList()
        set(value) {
            val had = field.isNotEmpty()
            field = value
            when {
                !had && value.isNotEmpty() -> notifyItemInserted(0)
                had && value.isEmpty() -> notifyItemRemoved(0)
                else -> notifyItemChanged(0)
            }
        }

    class Holder(val row: LinearLayout) : RecyclerView.ViewHolder(row)

    override fun getItemCount() = if (items.isEmpty()) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_collections_row, parent, false) as LinearLayout
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = holder.row
        row.removeAllViews()
        val inf = LayoutInflater.from(row.context)
        for (f in items) {
            val cell = inf.inflate(R.layout.item_collection_cell, row, false)
            ThumbnailLoader.load(cell.findViewById<ImageView>(R.id.col_cover), f.coverUri)
            cell.findViewById<TextView>(R.id.col_name).setText(when (f.scope) {
                Scope.FAV -> R.string.col_favorites
                Scope.SCREENS -> R.string.col_screenshots
                Scope.SELFIES -> R.string.col_selfies
                else -> R.string.col_people
            })
            cell.findViewById<TextView>(R.id.col_count).text = row.context.getString(R.string.items_count, f.count)
            cell.setOnClickListener { onClick(f) }
            row.addView(cell)
        }
    }
}
