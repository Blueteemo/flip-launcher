package com.flipos.launcher.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ControlCenterNavigationTest {
    private val move = ControlCenterNavigation::move
    private val up = ControlCenterNavigation.Direction.UP
    private val down = ControlCenterNavigation.Direction.DOWN
    private val left = ControlCenterNavigation.Direction.LEFT
    private val right = ControlCenterNavigation.Direction.RIGHT
    private fun focus(index: Int, column: Int) = ControlCenterNavigation.Focus(index, column)

    @Test fun tileEdgesDoNotWrap() {
        assertEquals(focus(0,0), move(focus(0,0), left))
        assertEquals(focus(2,2), move(focus(2,2), right))
        assertEquals(focus(3,0), move(focus(3,0), left))
        assertEquals(focus(5,2), move(focus(5,2), right))
    }

    @Test fun eachColumnIsRestoredAfterSliders() {
        for (column in 0..2) {
            val top = focus(column,column)
            val bottom = focus(3+column,column)
            val brightness = focus(6,column)
            val volume = focus(7,column)
            assertEquals(bottom, move(top, down))
            assertEquals(brightness, move(bottom, down))
            assertEquals(volume, move(brightness, down))
            assertEquals(volume, move(volume, down))
            assertEquals(brightness, move(volume, up))
            assertEquals(bottom, move(brightness, up))
            assertEquals(top, move(bottom, up))
            assertEquals(brightness, move(brightness, left))
        }
    }

    @Test fun profileDefaultsPreserveExplicitAppsAndBuiltIns() {
        assertEquals(HomeSoftKeyTarget.NOTICES, HomeSoftKeyTarget.resolve(null, false, true))
        assertEquals(HomeSoftKeyTarget.CONTROL_CENTER, HomeSoftKeyTarget.resolve(null, true, true))
        assertEquals(HomeSoftKeyTarget.CONTACTS, HomeSoftKeyTarget.resolve(null, true, false))
        val app = "com.example/.ContactList"
        for (right in listOf(false, true)) for (f21 in listOf(false, true)) {
            assertEquals(app, HomeSoftKeyTarget.resolve(app, right, f21))
            assertEquals(HomeSoftKeyTarget.CONTACTS, HomeSoftKeyTarget.resolve(HomeSoftKeyTarget.CONTACTS, right, f21))
            assertEquals(HomeSoftKeyTarget.CONTROL_CENTER, HomeSoftKeyTarget.resolve(HomeSoftKeyTarget.CONTROL_CENTER, right, f21))
        }
    }
}
