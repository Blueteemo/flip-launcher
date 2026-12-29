package com.flipos.launcher.ui

import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import com.flipos.launcher.R
import kotlin.math.roundToInt

/** Translucent material trial: no wallpaper access or runtime blur. */
internal object F21SoftKeyVisuals {
    enum class Position { LEFT, CENTER, RIGHT }

    fun heightPx(view: View, enabled: Boolean): Int =
        view.resources.getDimensionPixelSize(if (enabled) R.dimen.f21_softkey_height else R.dimen.softkey_height)

    fun applyLabel(view: TextView, position: Position, enabled: Boolean) {
        val r = view.resources
        val density = r.displayMetrics.density
        fun dp(value: Int) = (value * density).roundToInt()
        val size = if (!enabled) R.dimen.softkey_text
            else if (position == Position.CENTER) R.dimen.f21_softkey_center_text
            else R.dimen.f21_softkey_text
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, r.getDimension(size))
        if (position == Position.CENTER) view.setTypeface(Typeface.SANS_SERIF,
            if (enabled) Typeface.NORMAL else Typeface.BOLD)
        (view as? SoftKeyLabel)?.opticalCenter = enabled
        view.gravity = when (position) {
            Position.LEFT -> Gravity.START or Gravity.CENTER_VERTICAL
            Position.CENTER -> Gravity.CENTER
            Position.RIGHT -> Gravity.END or Gravity.CENTER_VERTICAL
        }
        val start = if (enabled) 8 else when (position) {
            Position.LEFT -> 18
            Position.CENTER -> 16
            Position.RIGHT -> 8
        }
        val end = if (enabled) 8 else when (position) {
            Position.LEFT -> 8
            Position.CENTER -> 16
            Position.RIGHT -> 18
        }
        val y = if (!enabled && position == Position.CENTER) 5 else 0
        view.setPaddingRelative(dp(start), dp(y), dp(end), dp(y))
    }
}
