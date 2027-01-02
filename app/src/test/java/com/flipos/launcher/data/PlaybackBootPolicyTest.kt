package com.flipos.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackBootPolicyTest {
    @Test fun transientPausedOrConnectingSessionsDuringBootDoNotShow() {
        assertEquals(30_000L, PlaybackBootPolicy.deferMs(0, false, false))
        assertEquals(15_000L, PlaybackBootPolicy.deferMs(15_000, false, false))
        assertEquals(4_000L, PlaybackBootPolicy.deferMs(26_000, false, false))
        assertEquals(1L, PlaybackBootPolicy.deferMs(29_999, false, false))
    }

    @Test fun actualPlaybackAlwaysShowsImmediately() {
        assertEquals(0L, PlaybackBootPolicy.deferMs(1_000, true, false))
        assertEquals(0L, PlaybackBootPolicy.deferMs(10_000, false, true))
        assertEquals(0L, PlaybackBootPolicy.deferMs(10_000, true, true))
    }

    @Test fun ordinaryUsageAndPersistentPausedSessionAreNotDelayed() {
        assertEquals(0L, PlaybackBootPolicy.deferMs(30_000, false, false))
        assertEquals(0L, PlaybackBootPolicy.deferMs(3_600_000, false, false))
    }
}
