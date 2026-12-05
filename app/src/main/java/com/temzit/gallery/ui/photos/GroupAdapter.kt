package com.temzit.gallery.ui.photos

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.data.media.GroupInfo
import com.temzit.gallery.util.ThumbnailLoader
import com.temzit.gallery.util.appLocale
import com.temzit.gallery.util.toWesternDigits
import java.text.SimpleDateFormat
import java.util.Date

/** Horizontal month/year cards: a picture from the group with the month or year on the start side. */
class GroupAdapter(private val onClick: (GroupInfo, String) -> Unit) :
    ListAdapter<GroupInfo, GroupAdapter.Holder>(DIFF) {

    inner class Holder(view: android.view.View) : RecyclerView.ViewHolder(view) {
        private val cover: ImageView = view.findViewById(R.id.group_cover)
        private val label: TextView = view.findViewById(R.id.group_label)
        private val count: TextView = view.findViewById(R.id.group_count)

        fun bind(g: GroupInfo) {
            ThumbnailLoader.load(cover, g.coverUri)
            val text = labelOf(g)
            label.text = text
            count.text = itemView.context.getString(R.string.items_count, g.count)
            itemView.setOnClickListener { onClick(g, text) }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_group_card, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(getItem(position))

    companion object {
        fun labelOf(g: GroupInfo): String =
            if (g.month < 0) g.year.toString()
            else SimpleDateFormat("LLLL yyyy", appLocale()).format(Date(g.from)).toWesternDigits()

        val DIFF = object : DiffUtil.ItemCallback<GroupInfo>() {
            override fun areItemsTheSame(a: GroupInfo, b: GroupInfo) = a.from == b.from && a.to == b.to
            override fun areContentsTheSame(a: GroupInfo, b: GroupInfo) = a == b
        }
    }
}
