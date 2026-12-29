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

/** A digit is dispatched only on the matched, uncanceled release.
 * Keep a long-press target tied to the actual rail order supplied at release.
 */
internal class F21DigitPress {
    sealed interface Result {
        data class Dial(val digit: String) : Result
        data class Launch(val appKey: String) : Result
    }

    private var pendingKeyCode: Int? = null

    fun reset() { pendingKeyCode = null }

    fun down(keyCode: Int, repeatCount: Int) {
        if (keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 && repeatCount == 0) {
            pendingKeyCode = keyCode
        }
    }

    fun up(keyCode: Int, canceled: Boolean, heldMillis: Long, longPressMillis: Long,
           shortcutAt: (Int) -> String?): Result? {
        if (keyCode != pendingKeyCode) return null
        pendingKeyCode = null
        if (canceled || keyCode !in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9) return null
        val index = keyCode - KeyEvent.KEYCODE_1
        if (heldMillis >= longPressMillis) {
            shortcutAt(index)?.let { return Result.Launch(it) }
        }
        return Result.Dial((index + 1).toString())
    }
}
