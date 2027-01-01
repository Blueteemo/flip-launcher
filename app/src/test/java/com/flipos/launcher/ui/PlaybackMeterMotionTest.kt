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

    @Test fun restAndIndependentCadences() {
        fun heights(time: Long) = (0..2).map { PlaybackMeterMotion.height(time, it) }
        assertEquals(listOf(7f, 14f, 10f), heights(PlaybackMeterMotion.REST_MS))
        assertEquals(listOf(900L, 1100L, 1300L), (0..2).map(PlaybackMeterMotion::periodMillis))
        for (column in 0..2) {
            val period = PlaybackMeterMotion.periodMillis(column)
            assertEquals(PlaybackMeterMotion.height(33L, column),
                PlaybackMeterMotion.height(period + 33L, column), .0001f)
        }
        assertTrue(heights(0L) != heights(900L))
        assertTrue(heights(0L) != heights(1100L))
        assertTrue(heights(0L) != heights(1300L))
        assertTrue((0L..1300L step 33L).map { heights(it) }.toSet().size > 24)
    }

    @Test fun continuousCurvesWithReducedSideBarRange() {
        for (column in 0..2) {
            val period = PlaybackMeterMotion.periodMillis(column)
            val max = if (column == 1) 14f else 12f
            for (time in 0L..period) {
                val h = PlaybackMeterMotion.height(time, column)
                assertTrue(h in 7f..max)
                val next = PlaybackMeterMotion.height(time + PlaybackMeterMotion.FRAME_INTERVAL_MS, column)
                assertTrue(abs(next-h) < .7f)
            }
            assertTrue(abs(PlaybackMeterMotion.height(period-1, column) -
                PlaybackMeterMotion.height(period+1, column)) < .04f)
        }
    }
}
