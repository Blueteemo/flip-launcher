package com.flipos.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PanelMotionSpecTest {
    @Test fun approvedGeometryAtReferenceWidth() {
        assertEquals(0.96f, DrawerMotion.DRAWER_STYLE.scale, 0f)
        assertEquals(0f, DrawerMotion.DRAWER_STYLE.offset(480), 0f)
        assertEquals(1f, DrawerMotion.PANEL_STYLE.scale, 0f)
        assertEquals(18f, DrawerMotion.PANEL_STYLE.offset(480), 0f)
        assertEquals(36f, DrawerMotion.PANEL_STYLE.offset(960), 0f)
        assertEquals(9f, DrawerMotion.PANEL_STYLE.offset(240), 0f)
    }

    @Test fun timingAndFallback() {
        assertEquals(180L, DrawerMotion.DURATION_MS)
        assertEquals(160L, DrawerMotion.EXIT_MS)
        assertEquals(1f, DrawerMotion.Style.FADE.scale, 0f)
        assertEquals(0f, DrawerMotion.Style.FADE.offset(480), 0f)
    }
}
