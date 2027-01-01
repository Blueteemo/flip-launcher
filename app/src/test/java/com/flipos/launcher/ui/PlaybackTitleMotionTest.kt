package com.flipos.launcher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTitleMotionTest {
    @Test fun relaxedTimingAndInvisibleResetSingleTitle() {
        val overflow = 48f
        val speed = 24f
        fun at(ms: Long) = PlaybackTitleMotion.offset(ms, overflow, speed)
        fun alpha(ms: Long) = PlaybackTitleMotion.opacity(ms, overflow, speed)
        assertEquals(24f, PlaybackTitleMotion.SPEED_DP_PER_SECOND, .001f)
        assertEquals(5640L, PlaybackTitleMotion.cycleMillis(overflow, speed))
        assertEquals(0f, at(1799L), .001f)
        assertEquals(0f, at(1800L), .001f)
        assertEquals(24f, at(2800L), .001f)
        assertEquals(48f, at(3800L), .001f)
        assertEquals(48f, at(5300L), .001f)
        assertEquals(1f, alpha(5300L), .001f)
        assertEquals(48f, at(5380L), .001f)
        assertEquals(.5f, alpha(5380L), .001f)
        assertTrue(alpha(5459L) < .001f)
        assertEquals(0f, at(5460L), .001f)
        assertEquals(0f, alpha(5460L), .001f)
        assertEquals(0f, at(5550L), .001f)
        assertEquals(.5f, alpha(5550L), .001f)
        assertEquals(0f, at(5640L), .001f)
        assertEquals(1f, alpha(5640L), .001f)
    }
    @Test fun noOverflowNeverMovesOrFades() {
        assertEquals(0f, PlaybackTitleMotion.offset(123456L, 0f, 24f), .001f)
        assertEquals(1f, PlaybackTitleMotion.opacity(123456L, 0f, 24f), .001f)
    }
}
