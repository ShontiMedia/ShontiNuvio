package com.nuvio.tv.ui.reshaped.livetv

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveDisplayFrameRateTest {
    @Test fun interlacedBroadcastRatesAreDoubled() {
        assertEquals(50f, liveDisplayFrameRate(25f), 0.001f)
        assertEquals(59.94f, liveDisplayFrameRate(29.97f), 0.01f)
        assertEquals(60f, liveDisplayFrameRate(30f), 0.001f)
    }

    @Test fun otherRatesAreKept() {
        assertEquals(50f, liveDisplayFrameRate(50f), 0.001f)
        assertEquals(23.976f, liveDisplayFrameRate(23.976f), 0.001f)
        assertEquals(24f, liveDisplayFrameRate(24f), 0.001f)
        assertEquals(59.94f, liveDisplayFrameRate(59.94f), 0.001f)
    }
}
