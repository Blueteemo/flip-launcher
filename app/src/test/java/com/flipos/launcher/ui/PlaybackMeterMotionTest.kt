package com.flipos.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PlaybackMeterMotionTest {
    @Test fun onlyVisiblePlayingCompactHomeAnimates() {
        for (active in listOf(false, true))
            for (compact in listOf(false, true))
                for (visible in listOf(false, true))
                    for (playing in listOf(false, true))
                        assertEquals(active && compact && visible && playing,
                            PlaybackMeterMotion.shouldAnimate(active, compact, visible, playing))
        assertTrue(PlaybackMeterMotion.FRAME_INTERVAL_MS in 30L..36L)
    }

    @Test fun restAndOriginalCadencePreserved() {
        fun heights(time: Long) = (0..2).map { PlaybackMeterMotion.height(time, it) }
        assertEquals(listOf(7f, 14f, 10f), heights(PlaybackMeterMotion.REST_MS))
        assertEquals(720L, PlaybackMeterMotion.cycleMillis)
        assertEquals(listOf(9f, 12f, 7f), heights(120L))
        assertEquals(heights(0L), heights(720L))
        assertEquals(heights(33L), heights(720L+33L))
        assertEquals(listOf(8f, 13f, 8.5f), heights(60L))
        assertTrue((0L until 720L step 33L).map { heights(it) }.toSet().size > 12)
    }

    @Test fun curveIsContinuousAndSubpixelAtApproxThirtyFps() {
        for (column in 0..2) {
            for (time in 0L..PlaybackMeterMotion.cycleMillis) {
                val h = PlaybackMeterMotion.height(time, column)
                assertTrue(h in 7f..14f)
                val next = PlaybackMeterMotion.height(time + PlaybackMeterMotion.FRAME_INTERVAL_MS, column)
                assertTrue(abs(next-h) < 1.3f)
            }
            for (boundary in 0L..PlaybackMeterMotion.cycleMillis step PlaybackMeterMotion.PHASE_MS) {
                val at = PlaybackMeterMotion.height(boundary, column)
                assertTrue(abs(at-PlaybackMeterMotion.height(boundary-1L, column))<.01f)
                assertTrue(abs(at-PlaybackMeterMotion.height(boundary+1L, column))<.01f)
            }
        }
    }
}
