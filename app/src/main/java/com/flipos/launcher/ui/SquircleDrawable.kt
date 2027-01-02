package com.flipos.launcher.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import androidx.annotation.ColorInt
import android.graphics.RectF
import com.flipos.launcher.data.IconShapeGeometry
import com.flipos.launcher.data.LauncherPrefs

/**
 * Shape-aware highlight behind focused/pressed/selected app icons.
 * Uses the same geometry as the icon mask, with a neutral rounded plate
 * for original artwork. Invisible outside those states.
 */
class SquircleDrawable(@ColorInt color: Int = 0) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = color
    }
    private val path = Path()
    private var visible = false
    private var shape = LauncherPrefs.IconShape.SQUIRCLE

    fun setMaskShape(mask: LauncherPrefs.IconShape) {
        val next = IconShapeGeometry.focusShape(mask)
        if (next == shape) return
        shape = next
        buildPath(bounds)
        invalidateSelf()
    }

    fun setColor(@ColorInt color: Int) {
        if (paint.color != color) {
            paint.color = color
            invalidateSelf()
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        buildPath(bounds)
    }

    private fun buildPath(bounds: Rect) {
        IconShapeGeometry.build(path, RectF(bounds), shape)
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val newVisible = state.contains(android.R.attr.state_pressed) ||
            state.contains(android.R.attr.state_focused) ||
            state.contains(android.R.attr.state_selected)
        if (newVisible == visible) return false
        visible = newVisible
        invalidateSelf()
        return true
    }

    override fun draw(canvas: Canvas) {
        if (!visible) return
        canvas.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

}
