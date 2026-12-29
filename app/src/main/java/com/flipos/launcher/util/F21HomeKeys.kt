package com.flipos.launcher.util

import android.view.KeyEvent
import java.util.Locale

/** Configurable translation of the Qin F21 Pro's physical soft keys. */
internal object F21HomeKeys {
    enum class Action { LEFT, MENU, RIGHT }

    enum class Profile(val key: String) {
        AUTO("auto"), GENERIC("generic"), F21_PRO("f21_pro");

        companion object {
            fun fromKey(key: String?): Profile = entries.firstOrNull { it.key == key } ?: AUTO
        }
    }

    fun enabled(model: String, profile: Profile): Boolean = when (profile) {
        Profile.AUTO -> isF21(model)
        Profile.GENERIC -> false
        Profile.F21_PRO -> true
    }

    fun isF21(model: String): Boolean =
        model.trim().replace('_', ' ').lowercase(Locale.ROOT) == "f21 pro"

    // Linux scan codes from the F21 physical keypad. A scan code of zero
    // is synthetic/system navigation, NOT the physical left/right soft key.
    fun action(model: String, keyCode: Int, scanCode: Int, profile: Profile = Profile.AUTO): Action? {
        if (!enabled(model, profile)) return null
        return when {
            keyCode == KeyEvent.KEYCODE_MENU && scanCode == 139 -> Action.LEFT
            keyCode == KeyEvent.KEYCODE_BACK && scanCode == 158 -> Action.RIGHT
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER && scanCode == 353 -> Action.MENU
            else -> null
        }
    }
}

/** Pairs physical left down/up; never fires on repeat, cancellation or an orphaned key-up. */
internal class F21LeftBackPress {
    private var pending = false

    fun reset() { pending = false }

    fun handle(action: F21HomeKeys.Action?, eventAction: Int, repeatCount: Int,
               canceled: Boolean, onBack: () -> Unit): Boolean {
        if (action != F21HomeKeys.Action.LEFT) return false
        return when (eventAction) {
            KeyEvent.ACTION_DOWN -> {
                if (repeatCount == 0) pending = true
                true
            }
            KeyEvent.ACTION_UP -> {
                val matched = pending
                pending = false
                if (matched && !canceled) onBack()
                true
            }
            else -> false
        }
    }
}
