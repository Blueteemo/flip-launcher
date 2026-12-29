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

    data class MenuSides(val leftLabel: String?, val rightLabel: String?, val rightBack: Boolean)

    /** Only menus with an explicit Back action swap sides in the F21 profile. */
    fun menuSides(model: String, profile: Profile, hasBack: Boolean,
                  left: String?, right: String?, backLabel: String): MenuSides =
        if (hasBack && enabled(model, profile)) MenuSides(right, left ?: backLabel, true)
        else MenuSides(left, right, false)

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

/** Pairs physical left soft-key down/up without repeating or firing after cancellation. */
internal class F21LeftSoftPress {
    private var pending = false

    fun reset() { pending = false }

    fun handle(action: F21HomeKeys.Action?, eventAction: Int, repeatCount: Int,
               canceled: Boolean, onActivate: () -> Unit): Boolean {
        if (action != F21HomeKeys.Action.LEFT) return false
        return when (eventAction) {
            KeyEvent.ACTION_DOWN -> {
                if (repeatCount == 0) pending = true
                true
            }
            KeyEvent.ACTION_UP -> {
                val matched = pending
                pending = false
                if (matched && !canceled) onActivate()
                true
            }
            else -> false
        }
    }
}

/** Launch pinned shortcuts at the long-press threshold; short releases dial.
 * A successful timeout consumes the press, so repeats and release cannot launch twice.
 */
internal class F21DigitPress {
    sealed interface Result {
        data class Dial(val digit: String) : Result
        data class Launch(val appKey: String) : Result
    }

    private var pendingKeyCode: Int? = null

    fun reset() { pendingKeyCode = null }

    fun down(keyCode: Int, repeatCount: Int): Boolean {
        if (keyCode !in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 || repeatCount != 0) return false
        pendingKeyCode = keyCode
        return true
    }

    fun isPending(keyCode: Int): Boolean = pendingKeyCode == keyCode

    fun timeout(keyCode: Int, shortcutAt: (Int) -> String?): Result.Launch? {
        if (!isPending(keyCode)) return null
        val app = shortcutAt(keyCode - KeyEvent.KEYCODE_1) ?: return null
        pendingKeyCode = null
        return Result.Launch(app)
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
