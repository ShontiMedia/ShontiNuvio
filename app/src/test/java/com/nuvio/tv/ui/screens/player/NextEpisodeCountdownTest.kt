package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class NextEpisodeCountdownTest {
    @Test
    fun `five seconds to cancel, fewer at the very end or when the viewer asked for it`() {
        val length = 45 * 60_000L
        assertEquals(5, NextEpisodeCountdown.seconds(false, length - 60_000L, length))
        assertEquals(4, NextEpisodeCountdown.seconds(false, length - 3_500L, length))
        assertEquals(3, NextEpisodeCountdown.seconds(false, length, length))
        assertEquals(5, NextEpisodeCountdown.seconds(false, 10_000L, 0L))
        assertEquals(3, NextEpisodeCountdown.seconds(true, length - 60_000L, length))
    }
}
