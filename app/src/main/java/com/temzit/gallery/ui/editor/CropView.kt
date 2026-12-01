package com.temzit.gallery.ui.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** Simple draggable crop rectangle over the displayed image. */
class CropView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dimPaint = Paint().apply { color = 0x88000000.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF; style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC2E7FF.toInt() }

    private var displayRect: RectF? = null
    private var crop = RectF()
    private var mode = MODE_NONE
    private var lastX = 0f
    private var lastY = 0f

    fun setDisplayRect(rect: RectF) {
        displayRect = RectF(rect)
        crop = RectF(rect).apply { inset(rect.width() * 0.08f, rect.height() * 0.08f) }
        invalidate()
    }

    /** Crop rect as 0..1 fractions of the displayed bitmap. */
    fun getCropFraction(): RectF {
        val d = displayRect ?: return RectF(0f, 0f, 1f, 1f)
        return RectF(
            ((crop.left - d.left) / d.width()).coerceIn(0f, 1f),
            ((crop.top - d.top) / d.height()).coerceIn(0f, 1f),
            ((crop.right - d.left) / d.width()).coerceIn(0f, 1f),
            ((crop.bottom - d.top) / d.height()).coerceIn(0f, 1f)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val d = displayRect ?: return
        canvas.drawRect(d.left, d.top, d.right, crop.top, dimPaint)
        canvas.drawRect(d.left, crop.bottom, d.right, d.bottom, dimPaint)
        canvas.drawRect(d.left, crop.top, crop.left, crop.bottom, dimPaint)
        canvas.drawRect(crop.right, crop.top, d.right, crop.bottom, dimPaint)
        canvas.drawRect(crop, borderPaint)
        // thirds
        val w3 = crop.width() / 3
        val h3 = crop.height() / 3
        canvas.drawLine(crop.left + w3, crop.top, crop.left + w3, crop.bottom, gridPaint)
        canvas.drawLine(crop.left + 2 * w3, crop.top, crop.left + 2 * w3, crop.bottom, gridPaint)
        canvas.drawLine(crop.left, crop.top + h3, crop.right, crop.top + h3, gridPaint)
        canvas.drawLine(crop.left, crop.top + 2 * h3, crop.right, crop.top + 2 * h3, gridPaint)
        // corner handles
        val hl = 36f
        val hw = 8f
        fun corner(cx: Float, cy: Float, dx: Float, dy: Float) {
            canvas.drawRect(cx, cy, cx + hl * dx, cy + hw * dy, handlePaint)
            canvas.drawRect(cx, cy, cx + hw * dx, cy + hl * dy, handlePaint)
        }
        corner(crop.left - hw, crop.top - hw, 1f, 1f)
        corner(crop.right + hw, crop.top - hw, -1f, 1f)
        corner(crop.left - hw, crop.bottom + hw, 1f, -1f)
        corner(crop.right + hw, crop.bottom + hw, -1f, -1f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val d = displayRect ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = hitMode(event.x, event.y)
                lastX = event.x; lastY = event.y
                return mode != MODE_NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x; lastY = event.y
                val minSize = 60f
                when (mode) {
                    MODE_MOVE -> {
                        val w = crop.width(); val h = crop.height()
                        crop.offset(dx, dy)
                        if (crop.left < d.left) crop.offset(d.left - crop.left, 0f)
                        if (crop.top < d.top) crop.offset(0f, d.top - crop.top)
                        if (crop.right > d.right) crop.offset(d.right - crop.right, 0f)
                        if (crop.bottom > d.bottom) crop.offset(0f, d.bottom - crop.bottom)
                        crop.set(crop.left, crop.top, crop.left + w, crop.top + h)
                    }
                    MODE_TL -> { crop.left = (crop.left + dx).coerceIn(d.left, crop.right - minSize); crop.top = (crop.top + dy).coerceIn(d.top, crop.bottom - minSize) }
                    MODE_TR -> { crop.right = (crop.right + dx).coerceIn(crop.left + minSize, d.right); crop.top = (crop.top + dy).coerceIn(d.top, crop.bottom - minSize) }
                    MODE_BL -> { crop.left = (crop.left + dx).coerceIn(d.left, crop.right - minSize); crop.bottom = (crop.bottom + dy).coerceIn(crop.top + minSize, d.bottom) }
                    MODE_BR -> { crop.right = (crop.right + dx).coerceIn(crop.left + minSize, d.right); crop.bottom = (crop.bottom + dy).coerceIn(crop.top + minSize, d.bottom) }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { mode = MODE_NONE; return true }
        }
        return false
    }

    private fun hitMode(x: Float, y: Float): Int {
        val r = 56f
        val nearL = kotlin.math.abs(x - crop.left) < r
        val nearR = kotlin.math.abs(x - crop.right) < r
        val nearT = kotlin.math.abs(y - crop.top) < r
        val nearB = kotlin.math.abs(y - crop.bottom) < r
        return when {
            nearL && nearT -> MODE_TL
            nearR && nearT -> MODE_TR
            nearL && nearB -> MODE_BL
            nearR && nearB -> MODE_BR
            crop.contains(x, y) -> MODE_MOVE
            else -> MODE_NONE
        }
    }

    companion object {
        private const val MODE_NONE = 0
        private const val MODE_MOVE = 1
        private const val MODE_TL = 2
        private const val MODE_TR = 3
        private const val MODE_BL = 4
        private const val MODE_BR = 5
    }
}
