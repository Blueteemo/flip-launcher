package com.flipos.launcher.util

import android.view.KeyEvent
import java.util.Locale

/** Device-local translation for the Qin F21 Pro's physical Home soft keys. */
internal object F21HomeKeys {
    enum class Action { LEFT, MENU, RIGHT }

    fun isF21(model: String): Boolean =
        model.trim().replace('_', ' ').lowercase(Locale.ROOT) == "f21 pro"

    // Linux scan codes from the F21 physical keypad. A scan code of zero
    // is synthetic/system navigation, NOT the physical left/right soft key.
    fun action(model: String, keyCode: Int, scanCode: Int): Action? {
        if (!isF21(model)) return null
        return when {
            keyCode == KeyEvent.KEYCODE_MENU && scanCode == 139 -> Action.LEFT
            keyCode == KeyEvent.KEYCODE_BACK && scanCode == 158 -> Action.RIGHT
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER && scanCode == 353 -> Action.MENU
            else -> null
        }
    }
}
