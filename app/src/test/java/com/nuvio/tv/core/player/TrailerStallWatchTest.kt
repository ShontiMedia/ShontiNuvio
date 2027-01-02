package com.nuvio.tv.core.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerStallWatchTest {
    @Test
    fun `stalls only after the timeout without new data`() {
        val watch = TrailerStallWatch(4_000)
        assertFalse(watch.isStalled(0, waitingForData = true, bufferedPositionMs = 10_000))
        assertFalse(watch.isStalled(3_500, waitingForData = true, bufferedPositionMs = 10_000))
        assertTrue(watch.isStalled(4_000, waitingForData = true, bufferedPositionMs = 10_000))
    }

    @Test
    fun `slow data is not a stall`() {
        val watch = TrailerStallWatch(4_000)
        for (step in 0L..10L) {
            assertFalse(watch.isStalled(step * 3_000, waitingForData = true, bufferedPositionMs = 10_000 + step))
        }
    }

    @Test
    fun `playing again starts the count over`() {
        val watch = TrailerStallWatch(4_000)
        watch.isStalled(0, waitingForData = true, bufferedPositionMs = 10_000)
        assertFalse(watch.isStalled(3_000, waitingForData = false, bufferedPositionMs = 10_000))
        assertFalse(watch.isStalled(5_000, waitingForData = true, bufferedPositionMs = 10_000))
    }
}
