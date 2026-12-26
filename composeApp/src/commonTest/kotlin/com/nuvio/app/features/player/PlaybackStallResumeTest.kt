package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackStallResumeTest {

    @Test
    fun closedStreamAfterPlaybackKeepsTheStalledPositionForTheNextPrepare() {
        val initialPositionMs = 1_193_023L
        val stalledPositionMs = 1_245_041L
        val session = PlaybackReopenSession(initialPositionMs)

        assertEquals(initialPositionMs, session.prepareStartPositionMs())
        session.onReady()

        val reopened = session.onFailure(
            failure = PlaybackSourceFailure.ClosedStream,
            positionMs = stalledPositionMs,
            durationMs = 2_721_803L,
        )

        assertTrue(reopened)
        assertEquals(stalledPositionMs, session.prepareStartPositionMs())
        assertTrue(session.probeAttempted)

        val adoptedRewoundPosition = session.onFailure(
            failure = PlaybackSourceFailure.ReadPositionOutOfRange,
            positionMs = initialPositionMs,
            durationMs = 2_721_803L,
        )

        assertFalse(adoptedRewoundPosition)
        assertEquals(stalledPositionMs, session.prepareStartPositionMs())
        assertFalse(
            useVodCacheForSource(
                vodCacheEnabled = true,
                youtubeChunked = false,
                adaptive = false,
                loopback = true,
            ),
        )
    }

    @Test
    fun startupFailureDoesNotReplaceTheInitialPosition() {
        val session = PlaybackReopenSession(initialPositionMs = 1_193_023L)

        val reopened = session.onFailure(
            failure = PlaybackSourceFailure.ClosedStream,
            positionMs = 0L,
            durationMs = 0L,
        )

        assertFalse(reopened)
        assertEquals(1_193_023L, session.prepareStartPositionMs())
        assertFalse(session.probeAttempted)
    }

    @Test
    fun lostConnectionIsTriedAgainWithGrowingWaits() {
        val session = PlaybackReopenSession(initialPositionMs = null)
        session.onReady()
        fun fail(positionMs: Long, durationMs: Long, offline: Boolean) =
            session.onFailure(PlaybackSourceFailure.ConnectionLost, positionMs, durationMs, deviceOffline = offline)

        assertTrue(fail(positionMs = 600_000L, durationMs = 2_700_000L, offline = true))
        val waits = mutableListOf(session.takeReopenDelayMs())
        // The next prepare fails before the length of the file is known.
        while (fail(positionMs = 600_000L, durationMs = 0L, offline = true)) waits += session.takeReopenDelayMs()

        assertEquals(listOf(0L, 2_000L, 4_000L, 6_000L, 8_000L, 10_000L), waits)
        assertEquals(600_000L, session.prepareStartPositionMs())
        assertEquals(6, session.resumeGeneration)

        session.onReady()
        assertTrue(fail(positionMs = 700_000L, durationMs = 2_700_000L, offline = false))
        assertTrue(fail(positionMs = 700_000L, durationMs = 0L, offline = false))
        assertTrue(fail(positionMs = 700_000L, durationMs = 0L, offline = false))
        assertFalse(fail(positionMs = 700_000L, durationMs = 0L, offline = false))
    }

    @Test
    fun seekWhileWaitingMovesTheReopenPosition() {
        val session = PlaybackReopenSession(initialPositionMs = null)
        session.onMovedWhileWaiting(5_000L)
        assertEquals(null, session.prepareStartPositionMs())

        session.onFailure(PlaybackSourceFailure.ConnectionLost, positionMs = 600_000L, durationMs = 2_700_000L)
        session.onMovedWhileWaiting(900_000L)
        assertEquals(900_000L, session.prepareStartPositionMs())
        session.onMovedWhileWaiting(0L)
        assertEquals(900_000L, session.prepareStartPositionMs())
    }

    @Test
    fun lostConnectionBeforePlaybackStartsIsNotReopened() {
        val session = PlaybackReopenSession(initialPositionMs = 1_000L)
        assertFalse(session.onFailure(PlaybackSourceFailure.ConnectionLost, positionMs = 0L, durationMs = 0L))
    }
}
