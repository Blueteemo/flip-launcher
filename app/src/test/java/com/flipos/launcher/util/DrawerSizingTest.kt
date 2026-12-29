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
    @Test fun measuredGridRowsConsumeAllAvailableHeightWithoutRoundingGaps() {
        assertEquals(listOf(156, 156, 157), (0 until 3).map { DrawerSizing.gridRowHeight(469, 3, it) })
        for (height in listOf(180, 320, 469, 640, 801)) {
            for (rows in 3..6) {
                val sizes = (0 until rows).map { DrawerSizing.gridRowHeight(height, rows, it) }
                assertEquals(height, sizes.sum())
                assertEquals(true, sizes.maxOrNull()!! - sizes.minOrNull()!! <= 1)
            }
        }
        assertEquals(0, DrawerSizing.gridRowHeight(0, 3, 0))
        assertEquals(0, DrawerSizing.gridRowHeight(469, 3, 3))
    }
}
