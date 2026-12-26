package com.nuvio.tv.reshaped.livetv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvContinuousClockTest {
    private val clock = LiveTvStreamClock()

    private fun video(seconds: Double) = clock.correct((seconds * 1_000_000).toLong(), leads = true)

    @Test
    fun `a continuous stream is left as it is`() {
        // Pictures arrive out of order (B-frames) and sound a little behind.
        listOf(0.0, 0.12, 0.04, 0.08, 0.02, 1.0, 0.7, 4.0).forEach {
            assertEquals((it * 1_000_000).toLong(), video(it))
        }
    }

    @Test
    fun `a jump back of the clock goes on right after the last picture`() {
        video(5_280.0)
        video(5_284.9)
        assertEquals(5_284_940_000L, video(4.0))
        assertEquals(5_285_940_000L, video(5.0))
    }

    @Test
    fun `sound and picture stay together around the jump`() {
        video(100.0)
        val pictureAfter = video(9_000.0)
        // Sound of the old piece still arrives, then sound of the new one.
        assertEquals(99_900_000L, video(99.9))
        assertEquals(pictureAfter + 20_000L, video(9_000.02))
    }

    @Test
    fun `subtitles follow the correction but never cause one`() {
        video(100.0)
        assertEquals(400_000_000L, clock.correct(400_000_000L, leads = false))
        assertEquals(101_000_000L, video(101.0))
        val picture = video(9_000.0)
        assertEquals(picture + 1_000_000L, clock.correct(9_001_000_000L, leads = false))
    }

    @Test
    fun `many jumps keep moving forward and a seek starts over`() {
        var last = video(50.0)
        listOf(3_000.0, 10.0, 7_000.0, 1.0, 9_000.0, 200.0).forEach {
            val next = video(it)
            assertTrue(next > last)
            last = next
        }
        clock.reset()
        assertEquals(600_000_000L, video(600.0))
    }
}
