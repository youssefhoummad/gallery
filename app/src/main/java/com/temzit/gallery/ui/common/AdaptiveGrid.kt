package com.temzit.gallery.ui.common

import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

object AdaptiveGrid {
    fun columns(widthDp: Float, tileDp: Int = 120): Int = (widthDp / tileDp).toInt().coerceIn(2, 12)
    fun bind(recycler: RecyclerView, grid: GridLayoutManager, tile: () -> Int = { 120 }, onChange: (Int) -> Unit = {}) {
        fun update() {
            if (recycler.width <= 0) return
            val count = columns(recycler.width / recycler.resources.displayMetrics.density, tile())
            if (grid.spanCount != count) { grid.spanCount = count; onChange(count); recycler.adapter?.notifyDataSetChanged() }
            else onChange(count)
        }
        recycler.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update() }
        recycler.post { update() }
    }
}
