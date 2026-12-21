package com.temzit.gallery.ui.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.google.android.material.color.MaterialColors

/**
 * The tick-mark slider under the photo, like the ruler in the reference: a fixed scale
 * with a small dot that moves along it. Value runs left to right (min to max) whatever
 * the layout direction, because the numbers read that way.
 */
class RulerSlider @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var min = -100f
    var max = 100f
    private var current = 0f

    var value: Float
        get() = current
        set(v) {
            val c = v.coerceIn(min, max)
            if (c == current) return
            current = c
            invalidate()
            onValue?.invoke(c)
        }

    var onValue: ((Float) -> Unit)? = null
    var onStart: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x338E8E93
        strokeWidth = 1f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x668E8E93
        strokeWidth = 1.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tracking = false

    init {
        dotPaint.color = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, 0xFF0B57D0.toInt())
    }

    private fun xFor(v: Float): Float {
        val pad = 8f * density
        val span = width - 2 * pad
        val f = if (max > min) (v - min) / (max - min) else 0.5f
        return pad + span * f
    }

    private fun valueFor(x: Float): Float {
        val pad = 8f * density
        val span = (width - 2 * pad).coerceAtLeast(1f)
        val f = ((x - pad) / span).coerceIn(0f, 1f)
        return min + (max - min) * f
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val baseline = h * 0.68f
        val step = 7f * density
        var x = 8f * density
        val end = width - 8f * density
        var i = 0
        while (x <= end) {
            val major = i % 5 == 0
            val len = if (major) 10f * density else 5f * density
            canvas.drawLine(x, baseline - len, x, baseline, if (major) centerPaint else tickPaint)
            x += step
            i++
        }
        // The zero point reads stronger than the rest of the scale.
        val zero = xFor(0f.coerceIn(min, max))
        canvas.drawLine(zero, baseline - 13f * density, zero, baseline, centerPaint)
        // Current value dot, floating just above the scale.
        canvas.drawCircle(xFor(current), baseline - 20f * density, 3.2f * density, dotPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = true
                onStart?.invoke()
                parent?.requestDisallowInterceptTouchEvent(true)
                value = valueFor(event.x)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                value = valueFor(event.x)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!tracking) return false
                tracking = false
                onStop?.invoke()
                return true
            }
        }
        return false
    }

    /** Moves the dot without telling the listener (used when switching tool or undoing). */
    fun setValueSilently(v: Float) {
        current = v.coerceIn(min, max)
        invalidate()
    }
}
