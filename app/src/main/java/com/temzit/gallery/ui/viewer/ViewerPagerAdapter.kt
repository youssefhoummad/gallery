package com.temzit.gallery.ui.viewer

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.temzit.gallery.util.applyBottomInset
import androidx.recyclerview.widget.RecyclerView
import com.temzit.gallery.R
import com.temzit.gallery.data.media.IdDate
import com.temzit.gallery.data.media.MediaItem
import com.temzit.gallery.data.media.MediaType
import com.bumptech.glide.Glide
import com.github.chrisbanes.photoview.PhotoView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class ViewerPagerAdapter(
    private val scope: CoroutineScope,
    private val idsProvider: () -> List<IdDate>,
    private val peek: (Int) -> MediaItem?,
    private val load: suspend (Int) -> MediaItem?,
    private val onPhotoTap: () -> Unit,
    private val onScaleChange: (Float) -> Unit,
    private val isCurrent: (Int) -> Boolean
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private val players = HashMap<Int, ExoPlayer>()

    override fun getItemCount(): Int = idsProvider().size

    override fun getItemViewType(position: Int): Int =
        if (idsProvider()[position].type == MediaType.VIDEO) TYPE_VIDEO else TYPE_PHOTO

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_VIDEO) {
            VideoHolder(inf.inflate(R.layout.item_viewer_video, parent, false))
        } else {
            PhotoHolder(inf.inflate(R.layout.item_viewer_photo, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = peek(position)
        if (item == null) {
            if (holder is PhotoHolder) Glide.with(holder.photo).clear(holder.photo)
            holder.itemView.tag = position
            scope.launch {
                val loaded = load(position) ?: return@launch
                if (holder.bindingAdapterPosition == position) bindFull(holder, position, loaded)
            }
        } else {
            bindFull(holder, position, item)
        }
    }

    private fun bindFull(holder: RecyclerView.ViewHolder, position: Int, item: MediaItem) {
        holder.itemView.tag = position
        when (holder) {
            is PhotoHolder -> {
                Glide.with(holder.photo)
                    .load(item.uri)
                    .fitCenter()
                    .dontAnimate()
                    .into(holder.photo)
                holder.photo.setOnPhotoTapListener { _, _, _ -> onPhotoTap() }
                holder.photo.setOnScaleChangeListener { scale, _, _ -> onScaleChange(scale) }
            }
            is VideoHolder -> {
                val player = players.getOrPut(position) {
                    ExoPlayer.Builder(holder.playerView.context).build()
                }
                holder.playerView.player = player
                val uri = androidx.media3.common.MediaItem.fromUri(item.uri)
                if (player.currentMediaItem != uri) {
                    player.setMediaItem(uri)
                    player.prepare()
                }
                player.playWhenReady = isCurrent(position)
                holder.playerView.setOnClickListener { }
            }
        }
    }

    fun play(position: Int) {
        players[position]?.play()
    }

    /**
     * Keeps the player map in step with a removed item: the player that belonged to the
     * removed position is released (otherwise it stays prepared and keeps a decoder) and
     * every player after it moves down one position with its item.
     */
    fun onItemRemoved(position: Int) {
        players.remove(position)?.release()
        if (players.isEmpty()) return
        val shifted = HashMap<Int, ExoPlayer>(players.size)
        for ((index, player) in players) shifted[if (index > position) index - 1 else index] = player
        players.clear()
        players.putAll(shifted)
    }

    fun pauseAll() {
        players.values.forEach { it.pause() }
    }

    fun releaseAll() {
        players.values.forEach { it.release() }
        players.clear()
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is VideoHolder) {
            holder.playerView.player = null
            // bindingAdapterPosition is unreliable at recycle time; the bind
            // position is stored in the tag.
            (holder.itemView.tag as? Int)?.let { players.remove(it)?.release() }
            holder.itemView.tag = null
        }
        super.onViewRecycled(holder)
    }

    inner class PhotoHolder(view: View) : RecyclerView.ViewHolder(view) {
        val photo: PhotoView = view.findViewById(R.id.photo)
    }

    inner class VideoHolder(view: View) : RecyclerView.ViewHolder(view) {
        val playerView: PlayerView = view.findViewById(R.id.player_view)

        init {
            playerView.findViewById<View>(androidx.media3.ui.R.id.exo_controller)?.applyBottomInset()
        }
    }

    companion object {
        const val TYPE_PHOTO = 0
        const val TYPE_VIDEO = 1
    }
}
