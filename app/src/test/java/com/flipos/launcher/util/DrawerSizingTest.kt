package com.flipos.launcher.util

import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerSizingTest {
    @Test fun existingThreeMenuSizeChoicesScaleListIconsAndNames() {
        assertEquals(DrawerSizing.ListSize(40, 16), DrawerSizing.listSize(80))
        assertEquals(DrawerSizing.ListSize(48, 18), DrawerSizing.listSize(100))
        assertEquals(DrawerSizing.ListSize(56, 20), DrawerSizing.listSize(120))
    }

    @Test fun historicalOutOfPresetValuesRemainBounded() {
        assertEquals(DrawerSizing.ListSize(40, 16), DrawerSizing.listSize(50))
        assertEquals(DrawerSizing.ListSize(48, 18), DrawerSizing.listSize(90))
        assertEquals(DrawerSizing.ListSize(56, 20), DrawerSizing.listSize(200))
    }
}
