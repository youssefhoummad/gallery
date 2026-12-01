package com.temzit.gallery.util

import android.net.Uri
import android.widget.ImageView
import com.temzit.gallery.R
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.engine.DiskCacheStrategy

/** Fixed-size thumbnails, RGB_565 decode (half the memory), decoded-thumbnail disk cache. */
object ThumbnailLoader {
    private const val THUMB = 200

    fun load(view: ImageView, uri: Uri?) {
        Glide.with(view).clear(view)
        if (uri == null) { view.setImageResource(R.drawable.bg_duration); return }
        Glide.with(view)
            .load(uri)
            .override(THUMB, THUMB)
            .centerCrop()
            .format(DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
            .placeholder(R.color.thumb_placeholder)
            .into(view)
    }
}
