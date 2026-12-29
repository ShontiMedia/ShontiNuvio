package com.nuvio.tv.shonti.music

import com.nuvio.tv.data.trailer.lastByteRange
import kotlinx.coroutines.test.runTest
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
        assertTrue(recovery.endedEarly("a", 60_000, 200_000, 0))
        assertFalse(recovery.endedEarly("a", 60_000, 200_000, 0))
    }

    @Test fun aSongPlayedToItsEndMovesOn() {
        assertFalse(recovery.endedEarly("a", 199_500, 200_000, 260_000))
        assertFalse(recovery.endedEarly("a", 60_000, 0, 0))
    }

    @Test fun aLinkIsCheckedAtItsLastByte() {
        assertEquals("bytes=999-999", lastByteRange("https://r1.googlevideo.com/videoplayback?expire=1&clen=1000&itag=140"))
        assertEquals("bytes=0-0", lastByteRange("https://r1.googlevideo.com/videoplayback?expire=1"))
    }

    @Test fun onlyAYouTubeFileOfAKnownSizeIsReadInPieces() {
        assertEquals(1000L, MusicPiecesDataSource.songSize("https://r1.googlevideo.com/videoplayback?clen=1000&itag=140"))
        assertNull(MusicPiecesDataSource.songSize("https://r1.googlevideo.com/videoplayback?itag=140"))
        assertNull(MusicPiecesDataSource.songSize("https://example.com/song.mp3?clen=1000"))
    }

    @Test fun aBrokenSongWaitsForTheNetworkWithoutUsingItsTries() = runTest {
        var checks = 0
        var lookUps = 0
        val waiting = mutableListOf<Boolean>()
        val link = findMusicLink(
            songBroke = true,
            isOnline = { ++checks > 20 },
            mayTryAgain = { error("no try is used while offline") },
            delayMs = { 0L },
            onWaiting = { waiting += it },
        ) { lookUps++; "new" }
        assertEquals(MusicLink.Found("new"), link)
        assertEquals(1, lookUps)
        assertEquals(listOf(true, false), waiting)
    }

    @Test fun aSongPickedOfflineWaitsInsteadOfBeingSkipped() = runTest {
        var online = false
        val link = findMusicLink(
            songBroke = false,
            isOnline = { online.also { online = true } },
            mayTryAgain = { false },
            delayMs = { 0L },
            onWaiting = {},
        ) { if (online) "link" else null }
        assertEquals(MusicLink.Found("link"), link)
    }

    @Test fun withANetworkTheTriesRunOut() = runTest {
        var lookUps = 0
        val link = findMusicLink(
            songBroke = true,
            isOnline = { true },
            mayTryAgain = { recovery.shouldRetry("a", 1_000) },
            delayMs = recovery::delayMs,
            onWaiting = { error("online") },
        ) { lookUps++; null }
        assertEquals(MusicLink.None, link)
        assertEquals(MusicRecovery.MAX_TRIES, lookUps)
    }

    @Test fun aLongTimeOfflineEndsTheWait() = runTest {
        val link = findMusicLink(true, { false }, { true }, { 0L }, {}) { error("offline") }
        assertEquals(MusicLink.Offline, link)
    }
}
