package com.flipos.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PanelMotionSpecTest {
    @Test fun pureFadeSelectedForBothPanels() {
        assertEquals(DrawerMotion.Style.FADE, DrawerMotion.DRAWER_STYLE)
        assertEquals(DrawerMotion.Style.FADE, DrawerMotion.PANEL_STYLE)
        for (style in listOf(DrawerMotion.DRAWER_STYLE, DrawerMotion.PANEL_STYLE)) {
            assertEquals(1f, style.scale, 0f)
            for (width in listOf(240, 480, 960)) assertEquals(0f, style.offset(width), 0f)
        }
    }

    @Test fun baselineBCGeometryPreservedForComparison() {
        assertEquals(0.96f, DrawerMotion.Style.DRAWER.scale, 0f)
        assertEquals(0f, DrawerMotion.Style.DRAWER.offset(480), 0f)
        assertEquals(1f, DrawerMotion.Style.PANEL.scale, 0f)
        assertEquals(18f, DrawerMotion.Style.PANEL.offset(480), 0f)
        assertEquals(36f, DrawerMotion.Style.PANEL.offset(960), 0f)
        assertEquals(9f, DrawerMotion.Style.PANEL.offset(240), 0f)
    }

    @Test fun handoffRequestsOnceMidMotionAndHasCompletionFallback() {
        var requests = 0
        val h = DrawerMotion.ExitHandoff { requests++ }
        h.frame(0)
        h.frame(79)
        assertEquals(0, requests)
        h.frame(80)
        assertEquals(1, requests)
        h.frame(150)
        h.complete()
        assertEquals(1, requests)
        val shortAnimation = DrawerMotion.ExitHandoff { requests++ }
        shortAnimation.complete()
        shortAnimation.frame(80)
        assertEquals(2, requests)
    }

    @Test fun timingAndFallback() {
        assertEquals(180L, DrawerMotion.DURATION_MS)
        assertEquals(160L, DrawerMotion.EXIT_MS)
        assertEquals(80L, DrawerMotion.EXIT_HANDOFF_MS)
        assertEquals(1f, DrawerMotion.Style.FADE.scale, 0f)
        assertEquals(0f, DrawerMotion.Style.FADE.offset(480), 0f)
    }
}
