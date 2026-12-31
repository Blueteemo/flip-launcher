package com.flipos.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Test
import com.flipos.launcher.data.LauncherPrefs.PlaybackCard

class PlaybackProgressTest {
    @Test fun defaultAndStableKeys() {
        assertEquals(PlaybackCard.STANDARD, PlaybackCard.fromKey(null))
        assertEquals(PlaybackCard.STANDARD, PlaybackCard.fromKey("future"))
        PlaybackCard.entries.forEach { assertEquals(it, PlaybackCard.fromKey(it.key)) }
    }

    @Test fun onlyPlayingAdvances() {
        assertEquals(6000L, PlaybackProgress.position(4000, 10000, 1000, 1f, true, 3000))
        assertEquals(4000L, PlaybackProgress.position(4000, 10000, 1000, 1f, false, 3000))
        assertEquals(4000L, PlaybackProgress.position(4000, 10000, 0, 1f, true, 3000))
        assertEquals(4000L, PlaybackProgress.position(4000, 10000, 4000, 1f, true, 3000))
    }

    @Test fun clampAndUnknownValues() {
        assertEquals(-1L, PlaybackProgress.position(-1, 10000, 1000, 1f, true, 3000))
        assertEquals(10000L, PlaybackProgress.position(9000, 10000, 1000, 1f, true, 3000))
        assertEquals(0L, PlaybackProgress.position(1000, 10000, 1000, -1f, true, 3000))
        assertEquals(6000L, PlaybackProgress.position(4000, 0, 1000, 1f, true, 3000))
        assertEquals(5000L, PlaybackProgress.position(4000, 10000, 1000, .5f, true, 3000))
    }

    @Test fun playingTakesPriorityButPausedStillVisible() {
        assertEquals(3, PlaybackProgress.priority(true, false, false))
        assertEquals(2, PlaybackProgress.priority(false, false, true))
        assertEquals(1, PlaybackProgress.priority(false, true, false))
        assertEquals(0, PlaybackProgress.priority(false, false, false))
    }
}
