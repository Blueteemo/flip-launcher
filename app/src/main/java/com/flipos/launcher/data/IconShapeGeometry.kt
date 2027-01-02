package com.flipos.launcher.data

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Shared geometry for icon masks and the larger, concentric focus plate. */
object IconShapeGeometry {
    /** Raw artwork (including transparent legacy icons with background disabled) is not masked. */
    fun renderedMask(shape: LauncherPrefs.IconShape, wrap: Boolean, adaptive: Boolean, legacyBackground: Boolean): LauncherPrefs.IconShape =
        if (wrap && (adaptive || legacyBackground)) shape else LauncherPrefs.IconShape.NONE

    fun focusShape(mask: LauncherPrefs.IconShape): LauncherPrefs.IconShape = mask

    /** Original art may have completely square corners. A shallow neutral
     * plate curve fits the 4dp outer inset without hiding the focus corners
     * under an arbitrarily shaped foreground icon. */
    const val RAW_FOCUS_RADIUS_FRACTION = 0.05f

    fun build(path: Path, bounds: RectF, shape: LauncherPrefs.IconShape) {
        path.reset()
        if (bounds.isEmpty) return
        when (shape) {
            LauncherPrefs.IconShape.CIRCLE -> path.addOval(bounds, Path.Direction.CW)
            LauncherPrefs.IconShape.SQUARE -> path.addRect(bounds, Path.Direction.CW)
            LauncherPrefs.IconShape.NONE -> {
                // NONE artwork bypasses the renderer's mask entirely; this
                // path is only used as a neutral focus background.
                val r = minOf(bounds.width(), bounds.height()) * RAW_FOCUS_RADIUS_FRACTION
                path.addRoundRect(bounds, r, r, Path.Direction.CW)
            }
            LauncherPrefs.IconShape.ROUNDED_SQUARE -> {
                val r = minOf(bounds.width(), bounds.height()) * 0.22f
                path.addRoundRect(bounds, r, r, Path.Direction.CW)
            }
            LauncherPrefs.IconShape.SQUIRCLE -> {
                val rx = bounds.width() / 2f
                val ry = bounds.height() / 2f
                for (i in 0..90) {
                    val t = 2 * Math.PI * i / 90
                    val ct = cos(t)
                    val st = sin(t)
                    val x = bounds.centerX() + rx * Math.copySign(abs(ct).pow(0.5), ct).toFloat()
                    val y = bounds.centerY() + ry * Math.copySign(abs(st).pow(0.5), st).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
            }
        }
    }
}
