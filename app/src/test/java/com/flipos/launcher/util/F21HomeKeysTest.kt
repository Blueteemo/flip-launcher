package com.flipos.launcher.util

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
