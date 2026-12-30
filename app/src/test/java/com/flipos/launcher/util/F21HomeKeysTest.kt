package com.flipos.launcher.util

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class F21HomeKeysTest {
    @Test fun physicalSoftKeysMatchHomeLabels() {
        val model = "F21 Pro"
        assertEquals(F21HomeKeys.Action.LEFT, F21HomeKeys.action(model, KeyEvent.KEYCODE_MENU, 139))
        assertEquals(F21HomeKeys.Action.MENU, F21HomeKeys.action(model, KeyEvent.KEYCODE_DPAD_CENTER, 353))
        assertEquals(F21HomeKeys.Action.RIGHT, F21HomeKeys.action(model, KeyEvent.KEYCODE_BACK, 158))
    }
    @Test fun syntheticBackAndOtherDevicesKeepNativeBehavior() {
        assertNull(F21HomeKeys.action("F21 Pro", KeyEvent.KEYCODE_BACK, 0))
        assertNull(F21HomeKeys.action("F21 Pro", KeyEvent.KEYCODE_MENU, 0))
        assertNull(F21HomeKeys.action("F21 Pro", KeyEvent.KEYCODE_DPAD_CENTER, 0))
        assertNull(F21HomeKeys.action("F21 Pro+", KeyEvent.KEYCODE_MENU, 139))
        assertNull(F21HomeKeys.action("another phone", KeyEvent.KEYCODE_BACK, 158))
        assertNull(F21HomeKeys.action("F21 Pro", KeyEvent.KEYCODE_DPAD_LEFT, 105))
    }
    @Test fun profilesDefaultToAutoAndAllowExplicitOverride() {
        val auto = F21HomeKeys.Profile.AUTO
        val generic = F21HomeKeys.Profile.GENERIC
        val f21 = F21HomeKeys.Profile.F21_PRO
        assertEquals(auto, F21HomeKeys.Profile.fromKey(null))
        assertEquals(auto, F21HomeKeys.Profile.fromKey("unknown"))
        assertEquals(generic, F21HomeKeys.Profile.fromKey("generic"))
        assertEquals(f21, F21HomeKeys.Profile.fromKey("f21_pro"))
        assertTrue(F21HomeKeys.enabled("F21_Pro", auto))
        assertFalse(F21HomeKeys.enabled("F21 Pro+", auto))
        assertNull(F21HomeKeys.action("F21 Pro", KeyEvent.KEYCODE_MENU, 139, generic))
        assertEquals(F21HomeKeys.Action.LEFT, F21HomeKeys.action("Other model", KeyEvent.KEYCODE_MENU, 139, f21))
        assertNull(F21HomeKeys.action("Other model", KeyEvent.KEYCODE_MENU, 0, f21))
        assertNull(F21HomeKeys.action("Other model", KeyEvent.KEYCODE_BACK, 0, f21))
    }

    @Test fun physicalLeftSoftActionOnlyFiresOnceOnMatchedUncanceledRelease() {
        val press = F21LeftSoftPress()
        val left = F21HomeKeys.Action.LEFT
        var backs = 0
        fun event(action: Int, repeat: Int = 0, canceled: Boolean = false) =
            press.handle(left, action, repeat, canceled) { backs++ }
        assertTrue(event(KeyEvent.ACTION_UP))
        assertEquals(0, backs)
        assertTrue(event(KeyEvent.ACTION_DOWN))
        assertTrue(event(KeyEvent.ACTION_DOWN, repeat = 1))
        assertEquals(0, backs)
        assertTrue(event(KeyEvent.ACTION_UP))
        assertTrue(event(KeyEvent.ACTION_UP))
        assertEquals(1, backs)
        event(KeyEvent.ACTION_DOWN)
        event(KeyEvent.ACTION_UP, canceled = true)
        assertEquals(1, backs)
        event(KeyEvent.ACTION_DOWN)
        press.reset()
        event(KeyEvent.ACTION_UP)
        assertEquals(1, backs)
        assertFalse(press.handle(F21HomeKeys.Action.RIGHT, KeyEvent.ACTION_UP, 0, false) { backs++ })
        assertEquals(1, backs)
    }
    @Test fun longDigitSelectsExactRailSlotAndShortDigitDials() {
        val press = F21DigitPress()
        val apps = listOf("java", "video", "files", "browser", "settings", "sixth", "seventh", "eighth", "ninth")
        fun release(keyCode: Int, held: Long, repeat: Boolean = false): F21DigitPress.Result? {
            press.down(keyCode, 0)
            if (repeat) press.down(keyCode, 1)
            return press.up(keyCode, false, held, 500L) { apps.getOrNull(it) }
        }
        assertEquals(F21DigitPress.Result.Dial("1"), release(KeyEvent.KEYCODE_1, 499L))
        for (i in apps.indices) {
            assertEquals(F21DigitPress.Result.Launch(apps[i]),
                release(KeyEvent.KEYCODE_1 + i, 500L, repeat = true))
        }
        press.down(KeyEvent.KEYCODE_6, 0)
        assertEquals(F21DigitPress.Result.Dial("6"),
            press.up(KeyEvent.KEYCODE_6, false, 1000L, 500L) { null })
    }

    @Test fun digitTimeoutLaunchesBeforeReleaseExactlyOnce() {
        val press = F21DigitPress()
        val key = KeyEvent.KEYCODE_3
        val shortcut: (Int) -> String? = { if (it == 2) "files" else null }
        assertTrue(press.down(key, 0))
        assertFalse(press.down(key, 1))
        assertEquals(F21DigitPress.Result.Launch("files"), press.timeout(key, shortcut))
        assertFalse(press.isPending(key))
        assertNull(press.timeout(key, shortcut))
        assertFalse(press.down(key, 2))
        assertNull(press.up(key, false, 700L, 500L, shortcut))
    }

    @Test fun digitTimeoutSkipsUnassignedStaleAndCanceledPresses() {
        val press = F21DigitPress()
        val key = KeyEvent.KEYCODE_3
        assertTrue(press.down(key, 0))
        assertNull(press.timeout(KeyEvent.KEYCODE_2) { "wrong" })
        assertNull(press.timeout(key) { null })
        assertEquals(F21DigitPress.Result.Dial("3"),
            press.up(key, false, 800L, 500L) { null })
        press.down(key, 0)
        press.up(key, true, 100L, 500L) { "files" }
        assertNull(press.timeout(key) { "files" })
        press.down(key, 0)
        press.reset()
        assertNull(press.timeout(key) { "files" })
    }

    @Test fun digitReleaseIgnoresCanceledRepeatedAndUnmatchedEvents() {
        val press = F21DigitPress()
        val key = KeyEvent.KEYCODE_1
        fun up(canceled: Boolean = false, keyCode: Int = key) =
            press.up(keyCode, canceled, 1000L, 500L) { "app" }
        assertNull(up())
        press.down(key, 0)
        assertNull(up(canceled = true))
        assertNull(up())
        press.down(key, 0)
        assertNull(up(keyCode = KeyEvent.KEYCODE_2))
        assertEquals(F21DigitPress.Result.Launch("app"), up())
        assertNull(up())
        press.down(key, 0)
        press.reset()
        assertNull(up())
    }
    @Test fun f21MenusSwapBackAndSecondaryLabelsOnlyForOptedInScreens() {
        val auto = F21HomeKeys.Profile.AUTO
        val generic = F21HomeKeys.Profile.GENERIC
        val f21 = F21HomeKeys.Profile.F21_PRO
        fun sides(model: String, profile: F21HomeKeys.Profile, hasBack: Boolean,
                  left: String?, right: String?) =
            F21HomeKeys.menuSides(model, profile, hasBack, left, right, "Back")
        assertEquals(F21HomeKeys.MenuSides(null, "Back", true),
            sides("F21 Pro", auto, true, "Back", null))
        assertEquals(F21HomeKeys.MenuSides("Options", "Back", true),
            sides("F21 Pro", auto, true, null, "Options"))
        assertEquals(F21HomeKeys.MenuSides("Clear", "Back", true),
            sides("F21 Pro", auto, true, "Back", "Clear"))
        assertEquals(F21HomeKeys.MenuSides("Dismiss", "Dismiss all", false),
            sides("F21 Pro", auto, false, "Dismiss", "Dismiss all"))
        assertEquals(F21HomeKeys.MenuSides("Back", "Options", false),
            sides("F21 Pro", generic, true, "Back", "Options"))
        assertEquals(F21HomeKeys.MenuSides("Back", "Options", false),
            sides("Other", auto, true, "Back", "Options"))
        assertEquals(F21HomeKeys.MenuSides("Options", "Back", true),
            sides("Other", f21, true, "Back", "Options"))
    }
    @Test fun menuHoldOpensAtThresholdOnceAndDoesNotOpenDrawerOnRelease() {
        val press = F21MenuPress()
        assertTrue(press.down(100L, 0))
        assertFalse(press.down(100L, 1))
        assertTrue(press.timeout(100L))
        assertFalse(press.timeout(100L))
        assertNull(press.up(100L, 900L, 500L, false))
        assertTrue(press.down(200L, 0))
        assertEquals(F21MenuPress.Release.SHORT, press.up(200L, 499L, 500L, false))
        assertTrue(press.down(300L, 0))
        assertEquals(F21MenuPress.Release.LONG, press.up(300L, 500L, 500L, false))
        assertTrue(press.down(400L, 0))
        press.reset()
        assertFalse(press.timeout(400L))
        assertNull(press.up(400L, 900L, 500L, false))
        assertTrue(press.down(500L, 0))
        assertNull(press.up(500L, 100L, 500L, true))
    }

    @Test fun settingsConsumesTransferredHeldMenuWithoutEatingNextPress() {
        val guard = F21MenuTransfer()
        guard.markOpened(100L)
        assertTrue(guard.consume(KeyEvent.ACTION_DOWN, 100L, 1))
        assertTrue(guard.consume(KeyEvent.ACTION_DOWN, 100L, 2))
        assertTrue(guard.consume(KeyEvent.ACTION_UP, 100L, 0))
        assertFalse(guard.consume(KeyEvent.ACTION_DOWN, 200L, 0))
        assertFalse(guard.consume(KeyEvent.ACTION_UP, 200L, 0))
        // Some window handoffs lose the old release; next downTime clears it.
        guard.markOpened(300L)
        assertFalse(guard.consume(KeyEvent.ACTION_DOWN, 400L, 0))
        assertFalse(guard.consume(KeyEvent.ACTION_UP, 300L, 0))
    }
}
