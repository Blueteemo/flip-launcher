package com.flipos.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue(PlaybackMeterMotion.INTERVAL_MS in 100L..140L)
    }

    @Test fun restMatchesOriginalGlyphAndLoopIsGentle() {
        fun heights(phase: Int) = (0..2).map { PlaybackMeterMotion.height(phase, it) }
        assertEquals(listOf(7f, 14f, 10f), heights(PlaybackMeterMotion.REST))
        var phase = PlaybackMeterMotion.REST
        val seen = mutableSetOf<List<Float>>()
        do {
            val before = heights(phase)
            assertTrue(before.all { it in 7f..14f })
            assertTrue(seen.add(before))
            phase = PlaybackMeterMotion.next(phase)
            val after = heights(phase)
            assertFalse(before == after)
            assertTrue(before.zip(after).all { (a,b) -> abs(a-b) <= 3f })
        } while (phase != PlaybackMeterMotion.REST)
        assertTrue(seen.size >= 4)
    }
}
