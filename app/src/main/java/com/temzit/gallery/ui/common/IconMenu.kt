package com.temzit.gallery.ui.common

import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.google.android.material.color.MaterialColors
import com.temzit.gallery.R

/** A popup menu with a modern icon beside every row and rounded corners. */
object IconMenu {
    class Entry(val id: Int, val icon: Int, val label: String)

    fun show(anchor: View, entries: List<Entry>, onPick: (Int) -> Unit) {
        val ctx = anchor.context
        val dp = ctx.resources.displayMetrics.density
        val surface = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorSurfaceContainer,
            MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorSurface, Color.WHITE))
        val onSurface = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
        val variant = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorOnSurfaceVariant, onSurface)

        val list = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(surface)
                cornerRadius = 16 * dp
            }
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            elevation = 4 * dp
        }
        // Transparent frame leaves room for the shadow around the rounded card.
        val frame = android.widget.FrameLayout(ctx).apply {
            val m = (16 * dp).toInt()
            setPadding(m, m, m, m)
            addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val popup = PopupWindow(frame, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.isOutsideTouchable = true

        entries.forEach { e ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (48 * dp).toInt()
                setPadding((16 * dp).toInt(), 0, (20 * dp).toInt(), 0)
                background = RippleDrawable(ColorStateList.valueOf(0x22000000), null, ColorDrawable(Color.WHITE))
                isClickable = true
                isFocusable = true
                setOnClickListener { popup.dismiss(); onPick(e.id) }
            }
            row.addView(ImageView(ctx).apply {
                setImageResource(e.icon)
                setColorFilter(variant, PorterDuff.Mode.SRC_IN)
            }, LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()))
            row.addView(TextView(ctx).apply {
                text = e.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(onSurface)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = (16 * dp).toInt()
            })
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        frame.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val screenW = ctx.resources.displayMetrics.widthPixels
        // Align the card with the anchor, kept fully on screen.
        val x = (loc[0] - (12 * dp).toInt()).coerceIn(0, (screenW - frame.measuredWidth).coerceAtLeast(0))
        popup.showAtLocation(anchor.rootView, Gravity.TOP or Gravity.LEFT, x, loc[1] + anchor.height - (16 * dp).toInt())
    }
}
