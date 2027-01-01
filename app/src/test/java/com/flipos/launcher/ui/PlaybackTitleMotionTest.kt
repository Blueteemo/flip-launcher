package com.flipos.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTitleMotionTest {
    @Test fun fullTitleHasAn850msHoldAtEachEndAndRepeatsWithoutGhosts() {
        val overflow = 64f
        val speed = 32f
        fun at(ms: Long) = PlaybackTitleMotion.offset(ms, overflow, speed)
        assertEquals(0f, at(849L), .001f)
        assertEquals(0f, at(850L), .001f)
        assertEquals(32f, at(1850L), .001f)
        assertEquals(64f, at(2850L), .001f)
        assertEquals(64f, at(3699L), .001f)
        assertEquals(0f, at(3700L), .001f)
    }
    @Test fun noOverflowNeverMoves() {
        assertEquals(0f, PlaybackTitleMotion.offset(123456L, 0f, 32f), .001f)
    }
}
