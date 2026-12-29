package com.nuvio.tv.shonti.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicNextUpTest {
    private val nextUp = MusicNextUp()

    private fun ask(song: String = "b", positionMs: Long = 60_000, loaded: Boolean = true, nowMs: Long = 0) =
        nextUp.shouldAsk(song, positionMs, 200_000, loaded, nowMs)

    @Test fun asksOnceTheSongIsLoadedOrNearItsEnd() {
        assertTrue(ask())
        assertFalse(ask(loaded = false, positionMs = 30_000))
        assertTrue(ask(loaded = false, positionMs = 45_000))
        assertTrue(ask(loaded = false, positionMs = 170_000))
    }

    @Test fun skippingThroughAListAsksForNothing() {
        assertFalse(ask(positionMs = 9_000))
    }

    @Test fun aSongIsAskedForOnlyOnceAlsoWhenNothingWasFound() {
        nextUp.asking("b")
        assertFalse(ask(nowMs = 1_000_000))
        assertTrue(ask(song = "c"))
    }

    @Test fun whatWasFoundIsUsedOnceAndOnlyForThatSong() {
        nextUp.asking("b")
        nextUp.found("b", "link", "video", 0)
        assertFalse(ask())
        assertNull(nextUp.readyFor("c", 0))
        assertEquals("link", nextUp.take("b", 1_000)?.url)
        assertNull(nextUp.take("b", 1_000))
    }

    @Test fun aLateAnswerForAnotherSongIsDropped() {
        nextUp.asking("b")
        nextUp.asking("c")
        nextUp.found("b", "link", null, 0)
        assertNull(nextUp.readyFor("b", 0))
        assertNull(nextUp.readyFor("c", 0))
    }

    @Test fun anOldLinkIsNotUsedAndIsAskedForAgain() {
        nextUp.asking("b")
        nextUp.found("b", "link", null, 0)
        assertNull(nextUp.readyFor("b", MusicNextUp.GOOD_FOR_MS))
        assertTrue(ask(nowMs = MusicNextUp.GOOD_FOR_MS))
    }

    @Test fun withoutANetworkItAsksAgainLater() {
        nextUp.asking("b")
        nextUp.offline("b", 0)
        assertFalse(ask(nowMs = 1_000))
        assertTrue(ask(nowMs = MusicNextUp.OFFLINE_WAIT_MS))
    }

    @Test fun aRefusedSongIsAskedForOnceMoreAfterAWhile() {
        nextUp.asking("b")
        nextUp.refused("b", 0)
        assertFalse(ask(nowMs = 1_000))
        assertTrue(ask(nowMs = MusicNextUp.REFUSED_WAIT_MS))
        nextUp.asking("b")
        nextUp.refused("b", 100_000)
        assertFalse(ask(nowMs = 1_000_000))
    }
}
