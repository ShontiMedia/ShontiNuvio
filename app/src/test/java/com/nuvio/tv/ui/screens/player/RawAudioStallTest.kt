package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class RawAudioStallTest {

    private fun next(
        previousMs: Long = 3_000L,
        rawAudio: Boolean = true,
        isPlaying: Boolean = true,
        tunneled: Boolean = false,
        lastPositionMs: Long? = 900L,
        positionMs: Long = 900L,
        bufferedPositionMs: Long = 40_000L,
    ) = RawAudioStallPolicy.stalledMs(
        previousMs, rawAudio, isPlaying, tunneled, lastPositionMs, positionMs, bufferedPositionMs
    )

    @Test
    fun `a still clock under raw audio adds up`() {
        assertEquals(4_000L, next())
        assertEquals(1_000L, next(previousMs = 0L))
    }

    @Test
    fun `anything that explains the still clock starts over`() {
        assertEquals("decoded audio", 0L, next(rawAudio = false))
        assertEquals("paused or loading", 0L, next(isPlaying = false))
        assertEquals("the tunnel has its own watch", 0L, next(tunneled = true))
        assertEquals("first check", 0L, next(lastPositionMs = null))
        assertEquals("playing", 0L, next(positionMs = 1_900L))
        assertEquals("moved back by a seek", 0L, next(positionMs = 0L))
        assertEquals("nothing loaded ahead", 0L, next(bufferedPositionMs = 1_000L))
    }

    @Test
    fun `a format is decoded from the start after two streams stalled on the same output`() {
        val memory = RawAudioStallMemory()
        memory.noteStall("hdmi", "audio/true-hd", "a")
        memory.noteStall("hdmi", "audio/true-hd", "a")
        memory.noteStall("hdmi", "audio/vnd.dts", "a")
        memory.noteStall("arc", "audio/true-hd", "b")
        assertEquals(emptySet<String>(), memory.decodedFormats("hdmi"))

        memory.noteStall("hdmi", "audio/true-hd", "b")
        assertEquals(setOf("audio/true-hd"), memory.decodedFormats("hdmi"))
        assertEquals(emptySet<String>(), memory.decodedFormats("arc"))
        assertEquals(emptySet<String>(), memory.decodedFormats(null))
    }
}
