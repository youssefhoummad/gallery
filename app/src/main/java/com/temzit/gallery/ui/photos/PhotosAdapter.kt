package com.temzit.gallery.ui.photos

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.data.media.MediaItem
import com.temzit.gallery.data.media.MediaListItem
import com.temzit.gallery.data.media.MediaType
import com.temzit.gallery.util.ThumbnailLoader
import com.temzit.gallery.util.formatDuration

class PhotosAdapter(
    private val onClick: (MediaItem) -> Unit,
    private val onLongClick: (MediaItem) -> Unit
) : PagingDataAdapter<MediaListItem, RecyclerView.ViewHolder>(DIFF) {

    var selection: Set<MediaItem> = emptySet()
        private set

    var selecting: Boolean = false

    /** Rebinds only the rows whose selection state flipped. */
    fun applySelection(value: Set<MediaItem>) {
        val old = selection
        if (old == value) return
        val toggled = (old - value).map { it.id } + (value - old).map { it.id }
        selection = value
        if (old.isEmpty() || value.isEmpty() || toggled.isEmpty()) {
            notifyDataSetChanged()
            return
        }
        var found = false
        snapshot().items.forEachIndexed { index, entry ->
            if (entry is MediaListItem.Entry && entry.item.id in toggled) {
                notifyItemChanged(index, PAYLOAD_SELECTION)
                found = true
            }
        }
        if (!found) notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is MediaListItem.Header -> TYPE_HEADER
        is MediaListItem.PersonHeader -> TYPE_PERSON_HEADER
        else -> TYPE_MEDIA
    }

    var spanCount = SPAN_COUNT

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        if (viewType == TYPE_PERSON_HEADER) {
            return PersonHeaderHolder(inf.inflate(R.layout.item_person_header, parent, false))
        }
        return if (viewType == TYPE_HEADER) {
            HeaderHolder(inf.inflate(R.layout.item_date_header, parent, false))
        } else {
            val size = parent.width / spanCount
            val v = inf.inflate(R.layout.item_media, parent, false)
            v.layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, if (size > 0) size else 400
            )
            MediaHolder(v)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is MediaListItem.Header -> (holder as HeaderHolder).bind(item)
            is MediaListItem.PersonHeader -> (holder as PersonHeaderHolder).bind(item)
            is MediaListItem.Entry -> {
                // Cell height depends on the current span count; re-apply on
                // every bind so recycled cells never keep a stale height after
                // a grid-density change.
                val parentW = (holder.itemView.parent as? View)?.width ?: 0
                if (parentW > 0) {
                    val h = parentW / spanCount
                    if (holder.itemView.layoutParams.height != h) {
                        holder.itemView.layoutParams =
                            holder.itemView.layoutParams.apply { height = h }
                    }
                }
                (holder as MediaHolder).bind(item.item)
            }
            null -> Unit
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: List<Any>) {
        if (payloads.contains(PAYLOAD_SELECTION)) {
            (getItem(position) as? MediaListItem.Entry)?.let { entry ->
                (holder as? MediaHolder)?.bindSelection(entry.item)
            }
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    inner class PersonHeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val face: ImageView = view.findViewById(R.id.person_face)
        private val name: TextView = view.findViewById(R.id.person_name)

        fun bind(header: MediaListItem.PersonHeader) {
            name.text = header.name ?: itemView.context.getString(R.string.people_unnamed)
            if (header.thumb != null) {
                face.setImageBitmap(android.graphics.BitmapFactory.decodeByteArray(header.thumb, 0, header.thumb.size))
            } else {
                face.setImageDrawable(null)
            }
        }
    }

    inner class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        fun bind(header: MediaListItem.Header) {
            (itemView as TextView).text = com.temzit.gallery.util.formatDay(header.dayStart)
        }
    }

    inner class MediaHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val thumb: ImageView = view.findViewById(R.id.thumb)
        private val duration: TextView = view.findViewById(R.id.duration)
        private val check: ImageView = view.findViewById(R.id.check)
        private val scrim: View = view.findViewById(R.id.selection_scrim)

        fun bind(item: MediaItem) {
            ThumbnailLoader.load(thumb, item.uri)
            if (item.type == MediaType.VIDEO) {
                duration.visibility = View.VISIBLE
                duration.text = formatDuration(item.durationMs)
            } else {
                duration.visibility = View.GONE
            }
            bindSelection(item)
            itemView.setOnClickListener { onClick(item) }
            itemView.setOnLongClickListener { onLongClick(item); true }
        }

        fun bindSelection(item: MediaItem) {
            val selected = selection.contains(item)
            scrim.visibility = if (selected) View.VISIBLE else View.GONE
            check.visibility = if (selected) View.VISIBLE else View.GONE
        }
    }

    companion object {
        const val SPAN_COUNT = 3
        const val TYPE_HEADER = 0
            const val TYPE_PERSON_HEADER = 2
        const val TYPE_MEDIA = 1
        const val PAYLOAD_SELECTION = "selection"

        val DIFF = object : DiffUtil.ItemCallback<MediaListItem>() {
            override fun areItemsTheSame(a: MediaListItem, b: MediaListItem): Boolean = when {
                a is MediaListItem.Header && b is MediaListItem.Header -> a.dayStart == b.dayStart
                a is MediaListItem.PersonHeader && b is MediaListItem.PersonHeader -> a.personId == b.personId
                a is MediaListItem.Entry && b is MediaListItem.Entry -> a.item.id == b.item.id
                else -> false
            }

            override fun areContentsTheSame(a: MediaListItem, b: MediaListItem): Boolean = a == b
        }
    }
}
