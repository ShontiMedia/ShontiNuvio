package com.nuvio.tv.shonti.music

import com.nuvio.tv.data.trailer.clientOfStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicRecoveryTest {
    private val recovery = MusicRecovery().apply { newSong("a") }

    @Test fun aSongThatBreaksOffGetsTwoNewLinksThenGivesUp() {
        assertTrue(recovery.shouldRetry("a", 1_000))
        assertEquals(0L, recovery.delayMs())
        assertTrue(recovery.shouldRetry("a", 60_000))
        assertTrue(recovery.delayMs() > 0)
        assertFalse(recovery.shouldRetry("a", 61_000))
    }

    @Test fun triesComeBackAfterAWhileAndWithAnotherSong() {
        repeat(2) { recovery.shouldRetry("a", 1_000) }
        assertFalse(recovery.shouldRetry("a", 2_000))
        assertTrue(recovery.shouldRetry("a", 1_000 + MusicRecovery.WINDOW_MS))
        recovery.shouldRetry("a", 1_000 + MusicRecovery.WINDOW_MS)
        assertTrue(recovery.shouldRetry("b", 1_001 + MusicRecovery.WINDOW_MS))
    }

    @Test fun endingWellShortOfItsLengthIsACutOnlyOnce() {
        assertTrue(recovery.endedEarly("a", 60_000, 200_000, 0, 0))
        assertFalse(recovery.endedEarly("a", 60_000, 200_000, 0, 1))
    }

    @Test fun aSongPlayedToItsEndMovesOn() {
        assertFalse(recovery.endedEarly("a", 199_500, 200_000, 260_000, 0))
        assertFalse(recovery.endedEarly("a", 60_000, 0, 0, 0))
    }

    @Test fun theClientOfALinkIsReadFromIt() {
        assertEquals("ios", clientOfStream("https://r1.googlevideo.com/videoplayback?expire=1&c=IOS&itag=140"))
        assertEquals("visionos", clientOfStream("https://r1.googlevideo.com/videoplayback?c=VISIONOS"))
        assertNull(clientOfStream("https://example.com/song.mp3?abc=IOS"))
        assertNull(clientOfStream(null))
    }
}
