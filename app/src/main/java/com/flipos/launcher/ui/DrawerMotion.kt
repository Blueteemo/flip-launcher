package com.flipos.launcher.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.TransitionDrawable
import androidx.core.content.ContextCompat
import com.flipos.launcher.R

/** F21 transition geometry. The wallpaper is stable; only its scrim and a small
 * content offset change. Status/soft-key positions stay entirely out of motion. */
internal object DrawerMotion {
    const val DURATION_MS = 110L
    const val ENTRY_ALPHA = 0.94f
    fun offset(context: Context): Float = 6f * context.resources.displayMetrics.density

    fun background(context: Context, toDrawer: Boolean): TransitionDrawable {
        val home = requireNotNull(ContextCompat.getDrawable(context, R.drawable.bg_home_scrim)).mutate()
        val menu = ColorDrawable(ContextCompat.getColor(context, R.color.kai_overlay))
        return TransitionDrawable(if (toDrawer) arrayOf(home, menu) else arrayOf(menu, home)).apply {
            isCrossFadeEnabled = true
        }
    }
}
