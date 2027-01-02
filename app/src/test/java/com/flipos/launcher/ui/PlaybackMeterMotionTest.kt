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

    @Test fun stillIconAndStablePhase() {
        fun heights(time: Long) = (0..2).map { PlaybackMeterMotion.height(time, it) }
        assertEquals(List(3) { PlaybackMeterMotion.REST_HEIGHT }, heights(0))
        val period = PlaybackMeterMotion.PERIOD_MS
        for (column in 0..2) {
            assertEquals(PlaybackMeterMotion.height(200L, column),
                PlaybackMeterMotion.height(period + 200L, column), .0001f)
            assertEquals(PlaybackMeterMotion.height(200L, column),
                PlaybackMeterMotion.height(period * 100000 + 200L, column), .0001f)
        }
        assertTrue(heights(250L).toSet().size == 3)
        assertTrue((0L..period step 33L).map { heights(it) }.toSet().size > 24)
    }

    @Test fun wideExcursionWithoutDiscontinuousSteps() {
        val period = PlaybackMeterMotion.PERIOD_MS
        for (column in 0..2) {
            val heights = (period..period*2).map { PlaybackMeterMotion.height(it, column) }
            assertTrue(heights.min() < 3f)
            assertTrue(heights.max() > 13.8f)
            for (time in 0L..period*2) {
                val h = PlaybackMeterMotion.height(time, column)
                assertTrue(h in PlaybackMeterMotion.MIN_HEIGHT..PlaybackMeterMotion.MAX_HEIGHT)
                val next = PlaybackMeterMotion.height(time + 1L, column)
                assertTrue(abs(next-h) < .15f)
            }
        }
    }
}
