package com.nuvio.tv.reshaped.livetv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvGuideHoldTest {
    private val hold = LiveTvGuideHold(maxHoldMs = 1_000)

    @Test fun waitsOnlyWhilePlayingWithAGuideToShow() {
        assertFalse(hold.holds(playing = false, guideShown = true, nowMs = 0))
        assertFalse(hold.holds(playing = true, guideShown = false, nowMs = 0))
        assertTrue(hold.holds(playing = true, guideShown = true, nowMs = 0))
    }

    @Test fun neverWaitsForGoodAndStartsOverAfterARead() {
        assertTrue(hold.holds(true, true, 100))
        hold.holds(false, true, 500) // between two channels
        assertTrue(hold.holds(true, true, 1_099))
        assertFalse(hold.holds(true, true, 1_100))
        hold.finished()
        assertTrue(hold.holds(true, true, 1_200))
    }

    @Test fun aClockSetBackStartsTheWaitOver() {
        assertTrue(hold.holds(true, true, 50_000))
        assertTrue(hold.holds(true, true, 10))
        assertFalse(hold.holds(true, true, 1_010))
    }
}
