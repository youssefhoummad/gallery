package com.temzit.gallery.ui.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt
import com.temzit.gallery.R

/**
 * The value capsule from his reference: a rounded bar holding a reset icon, a tick scale
 * whose ticks turn accent-coloured up to the current value, a vertical indicator line, and
 * the number on the other side. Value runs left to right whatever the layout direction.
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
    var onReset: (() -> Unit)? = null
    var valueText: ((Float) -> String)? = null

    private val density = resources.displayMetrics.density
    private val capsulePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val activeTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = 18f * density
        isFakeBoldText = true
    }
    private var resetIcon: android.graphics.drawable.Drawable? = null
    private var tracking = false
    private var resetPressed = false

    init {
        val primary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, 0xFF0B57D0.toInt())
        val surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHighest, 0xFFEDEEF2.toInt())
        val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0xFF1B1B1F.toInt())
        val onSurfaceVariant = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF8E8E93.toInt())
        capsulePaint.color = surface
        tickPaint.color = (onSurfaceVariant and 0x00FFFFFF) or 0x66000000
        tickPaint.strokeWidth = 2f * density
        activeTickPaint.color = primary
        activeTickPaint.strokeWidth = 2.6f * density
        indicatorPaint.color = onSurface
        indicatorPaint.strokeWidth = 1.6f * density
        valuePaint.color = primary
        resetIcon = ContextCompat.getDrawable(context, R.drawable.ic_undo)?.mutate()?.apply {
            setTint(onSurfaceVariant)
        }
    }

    private val scaleLeft get() = 62f * density
    // Room for the widest number ("+100"), so the value never runs into the ticks.
    private val scaleRight get() = width - 84f * density

    private fun xFor(v: Float): Float {
        val span = (scaleRight - scaleLeft).coerceAtLeast(1f)
        val f = if (max > min) (v - min) / (max - min) else 0.5f
        return scaleLeft + span * f
    }

    private fun valueFor(x: Float): Float {
        val span = (scaleRight - scaleLeft).coerceAtLeast(1f)
        val f = ((x - scaleLeft) / span).coerceIn(0f, 1f)
        return min + (max - min) * f
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val radius = h / 2f
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), h), radius, radius, capsulePaint)

        val iconSize = 22f * density
        val iconLeft = 18f * density
        val iconTop = (h - iconSize) / 2f
        resetIcon?.let {
            it.setBounds(iconLeft.roundToInt(), iconTop.roundToInt(),
                (iconLeft + iconSize).roundToInt(), (iconTop + iconSize).roundToInt())
            it.draw(canvas)
        }

        val indicatorX = xFor(current)
        val baseline = h / 2f
        var x = scaleLeft
        val step = 5.5f * density
        var i = 0
        while (x <= scaleRight) {
            val major = i % 5 == 0
            val active = x <= indicatorX
            val len = if (major) 15f * density else 9f * density
            canvas.drawLine(x, baseline - len / 2f, x, baseline + len / 2f,
                if (active) activeTickPaint else tickPaint)
            x += step
            i++
        }

        canvas.drawLine(indicatorX, 6f * density, indicatorX, h - 6f * density, indicatorPaint)

        val label = valueText?.invoke(current) ?: current.roundToInt().toString()
        canvas.drawText(label, width - 16f * density, baseline - (valuePaint.descent() + valuePaint.ascent()) / 2f, valuePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetPressed = event.x < scaleLeft - 4f * density
                if (resetPressed) { invalidate(); return true }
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
            MotionEvent.ACTION_UP -> {
                if (resetPressed) {
                    resetPressed = false
                    onReset?.invoke()
                    invalidate()
                    return true
                }
                if (!tracking) return false
                tracking = false
                onStop?.invoke()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                resetPressed = false
                if (tracking) { tracking = false; onStop?.invoke() }
                invalidate()
                return true
            }
        }
        return false
    }

    /** Moves the indicator without telling the listener (tool switch, undo). */
    fun setValueSilently(v: Float) {
        current = v.coerceIn(min, max)
        invalidate()
    }
}
