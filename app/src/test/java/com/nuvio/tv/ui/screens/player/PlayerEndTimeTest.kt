package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerEndTimeTest {
    @Test
    fun remainingTimeFollowsThePlaybackSpeed() {
        assertEquals(60_000L, remainingPlaybackMs(30_000L, 90_000L, 1f))
        assertEquals(30_000L, remainingPlaybackMs(30_000L, 90_000L, 2f))
        assertEquals(120_000L, remainingPlaybackMs(30_000L, 90_000L, 0.5f))
    }

    @Test
    fun unknownDurationHasNoEndTime() {
        assertNull(remainingPlaybackMs(30_000L, 0L, 1f))
        assertNull(remainingPlaybackMs(30_000L, -1L, 1f))
    }

    @Test
    fun positionOutsideTheVideoIsClamped() {
        assertEquals(0L, remainingPlaybackMs(95_000L, 90_000L, 1f))
        assertEquals(90_000L, remainingPlaybackMs(-5_000L, 90_000L, 1f))
    }

    @Test
    fun invalidSpeedCountsAsNormalSpeed() {
        assertEquals(60_000L, remainingPlaybackMs(30_000L, 90_000L, 0f))
    }
}
