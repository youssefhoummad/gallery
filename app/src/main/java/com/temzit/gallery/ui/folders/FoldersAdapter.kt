package com.temzit.gallery.ui.folders

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.data.media.FolderInfo
import com.temzit.gallery.util.ThumbnailLoader

class FoldersAdapter(
    private val onClick: (FolderInfo) -> Unit,
    private val onLongClick: (FolderInfo) -> Unit = {}
) : ListAdapter<FolderInfo, FoldersAdapter.Holder>(DIFF) {

    var gridMode = false

    /** Bucket ids pinned to the top; those folders show a pin icon by the name. */
    var pinned: Set<Long> = emptySet()

    inner class Holder(parent: ViewGroup, viewType: Int) : RecyclerView.ViewHolder(
        LayoutInflater.from(parent.context).inflate(
            if (viewType == 1) R.layout.item_folder_grid else R.layout.item_folder, parent, false
        )
    ) {
        private val cover: ImageView = itemView.findViewById(R.id.cover)
        private val name: TextView = itemView.findViewById(R.id.name)
        private val count: TextView = itemView.findViewById(R.id.count)

        init {
            if (gridMode) {
                cover.post {
                    val w = cover.width
                    if (w > 0) cover.layoutParams = cover.layoutParams.apply { height = w }
                }
            }
        }

        fun bind(folder: FolderInfo) {
            ThumbnailLoader.load(cover, folder.coverUri)
            val ctx = itemView.context
            name.text = when (folder.scope) {
                com.temzit.gallery.data.media.Scope.FAV -> ctx.getString(R.string.col_favorites)
                com.temzit.gallery.data.media.Scope.SCREENS -> ctx.getString(R.string.col_screenshots)
                com.temzit.gallery.data.media.Scope.SELFIES -> ctx.getString(R.string.col_selfies)
                com.temzit.gallery.data.media.Scope.PEOPLE -> ctx.getString(R.string.col_people)
                else -> folder.name
            }
            val isPinned = folder.bucketIds.any { it in pinned }
            name.setCompoundDrawablesRelativeWithIntrinsicBounds(if (isPinned) R.drawable.ic_pin else 0, 0, 0, 0)
            name.compoundDrawablePadding = (6 * itemView.resources.displayMetrics.density).toInt()
            name.contentDescription = if (isPinned)
                itemView.context.getString(R.string.folder_pinned_desc, folder.name) else null
            if (folder.scope != null) name.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            count.text = itemView.context.getString(R.string.items_count, folder.count)
            itemView.setOnClickListener { onClick(folder) }
            itemView.setOnLongClickListener { onLongClick(folder); true }
        }
    }

    override fun getItemViewType(position: Int) = if (gridMode) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent, viewType)
    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<FolderInfo>() {
            override fun areItemsTheSame(a: FolderInfo, b: FolderInfo) = a.bucketId == b.bucketId && a.scope == b.scope
            override fun areContentsTheSame(a: FolderInfo, b: FolderInfo) = a == b
        }
    }
}
