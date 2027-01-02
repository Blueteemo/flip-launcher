package com.flipos.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RailUnderlineGeometryTest {
    @Test fun f21LineIsCenteredAndBelowArtwork() {
        val line = RailUnderlineGeometry.line(109, 104, 70, 1.3f)!!
        assertEquals(54.5f, line.left + line.width / 2f, .01f)
        assertEquals(31.2f, line.width, .01f)
        assertEquals(92.2f, line.top, .01f)
        assertEquals(2.6f, line.height, .01f)
        assertTrue(line.top + line.height < 104)
    }
    @Test fun shortRailKeepsLineInsideSlotOrHidesBeforeRealLayout() {
        val line = RailUnderlineGeometry.line(55, 42, 34, 1f)
        assertNotNull(line)
        line!!
        assertTrue(line.top >= 38f && line.top + line.height <= 42f)
        assertNull(RailUnderlineGeometry.line(55, 42, 42, 1f))
        assertNull(RailUnderlineGeometry.line(0, 0, 0, 1f))
    }
}
