package com.flipos.launcher.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.annotation.ColorInt
import kotlin.math.min

/** The discrete, centered focus line for a keypad home shortcut.
 * Keep the artwork and its 5-row slot exactly as measured by HomeRailAdapter.
 */
internal object RailUnderlineGeometry {
    data class Line(val left: Float, val top: Float, val width: Float, val height: Float)

    fun line(width: Int, height: Int, iconSize: Int, density: Float): Line? {
        if (width <= 0 || height <= 0 || iconSize <= 0 || density <= 0f) return null
        val iconBottom = height / 2f + iconSize / 2f
        val bottomRoom = height - iconBottom
        if (bottomRoom < 2f) return null
        val lineHeight = min(2f * density, bottomRoom / 2f)
        val gap = min(4f * density, bottomRoom - lineHeight)
        val lineWidth = min(24f * density, min(width.toFloat(), iconSize * 0.48f))
        return Line((width - lineWidth) / 2f, iconBottom + gap, lineWidth, lineHeight)
    }
}

internal class RailUnderlineDrawable(
    private val density: Float,
    @ColorInt color: Int,
    private var iconSize: Int,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val rect = RectF()
    private var active = false

    fun setIconSize(value: Int) {
        if (iconSize != value) {
            iconSize = value
            invalidateSelf()
        }
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val next = state.contains(android.R.attr.state_focused) ||
            state.contains(android.R.attr.state_pressed)
        if (next == active) return false
        active = next
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        if (!active) return
        val line = RailUnderlineGeometry.line(bounds.width(), bounds.height(), iconSize, density) ?: return
        rect.set(bounds.left + line.left, bounds.top + line.top,
            bounds.left + line.left + line.width, bounds.top + line.top + line.height)
        canvas.drawRoundRect(rect, line.height / 2f, line.height / 2f, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
