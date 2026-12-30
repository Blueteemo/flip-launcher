package com.flipos.launcher.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.TransitionDrawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.flipos.launcher.R

/** Only the content plane moves; wallpaper, status icons and soft keys are stationary. */
internal object DrawerMotion {
    const val DURATION_MS = 180L
    const val EXIT_MS = 160L
    const val EDGE_ALPHA = 0.45f

    enum class Style(val scale: Float, val offsetAt480: Float) {
        FADE(1f, 0f), DRAWER(0.96f, 0f), PANEL(1f, 18f);
        fun offset(width: Int): Float = offsetAt480 * width.coerceAtLeast(1) / 480f
    }

    // One-line fallback if a performance/physical acceptance test favors A.
    val DRAWER_STYLE = Style.DRAWER
    val PANEL_STYLE = Style.PANEL

    fun prepare(view: View, style: Style) {
        view.animate().cancel()
        view.alpha = EDGE_ALPHA
        view.scaleX = style.scale
        view.scaleY = style.scale
        view.translationX = style.offset(view.resources.displayMetrics.widthPixels)
        view.translationY = 0f
    }

    fun enter(view: View) {
        // Called one frame after measured pre-draw, not while loading content.
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).translationX(0f)
            .setDuration(DURATION_MS).setInterpolator(DecelerateInterpolator(1.5f))
            .withEndAction(null).start()
    }

    fun exit(view: View, style: Style, finish: () -> Unit) {
        view.animate().cancel()
        view.animate().alpha(EDGE_ALPHA).scaleX(style.scale).scaleY(style.scale)
            .translationX(style.offset(view.resources.displayMetrics.widthPixels))
            .setDuration(EXIT_MS).setInterpolator(DecelerateInterpolator(1.5f))
            .withEndAction { finish() }.start()
    }

    fun reset(view: View) {
        view.animate().cancel()
        view.alpha = 1f
        view.scaleX = 1f
        view.scaleY = 1f
        view.translationX = 0f
        view.translationY = 0f
    }

    fun background(context: Context, toDrawer: Boolean): TransitionDrawable {
        val home = requireNotNull(ContextCompat.getDrawable(context, R.drawable.bg_home_scrim)).mutate()
        val menu = ColorDrawable(ContextCompat.getColor(context, R.color.kai_overlay))
        return TransitionDrawable(if (toDrawer) arrayOf(home, menu) else arrayOf(menu, home)).apply {
            isCrossFadeEnabled = true
        }
    }
}
