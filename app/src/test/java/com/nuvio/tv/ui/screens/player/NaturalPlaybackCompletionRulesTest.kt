package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NaturalPlaybackCompletionRulesTest {

    @Test
    fun `real episode end is treated as natural completion`() {
        assertTrue(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 2_400_000L // 40 min
            )
        )
    }

    @Test
    fun `short debrid placeholder is not natural completion`() {
        // Comet-style cache-sync / error clips are a few seconds long.
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 5_000L
            )
        )
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 30_000L
            )
        )
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 120_999L
            )
        )
    }

    @Test
    fun `just over placeholder threshold is natural completion`() {
        assertTrue(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 121_000L
            )
        )
    }

    @Test
    fun `no first frame is not natural completion`() {
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = false,
                hasFatalError = false,
                durationMs = 2_400_000L
            )
        )
    }

    @Test
    fun `fatal error is not natural completion`() {
        assertFalse(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = true,
                durationMs = 2_400_000L
            )
        )
    }

    @Test
    fun `zero or unknown duration is still allowed when first frame rendered`() {
        // Match external-player behavior: missing duration is left to the normal path.
        assertTrue(
            shouldTreatAsNaturalPlaybackCompletion(
                hasRenderedFirstFrame = true,
                hasFatalError = false,
                durationMs = 0L
            )
        )
    }

    @Test
    fun `isShortPlaceholderDuration covers error and cache-sync clips`() {
        assertTrue(isShortPlaceholderDuration(1L))
        assertTrue(isShortPlaceholderDuration(5_000L))
        assertTrue(isShortPlaceholderDuration(120_999L))
        assertFalse(isShortPlaceholderDuration(0L))
        assertFalse(isShortPlaceholderDuration(121_000L))
        assertFalse(isShortPlaceholderDuration(2_400_000L))
    }

    @Test
    fun `a file that ends at once never opened`() {
        fun ended(endMs: Long, frame: Boolean = true, video: Boolean = true, error: Boolean = false, live: Boolean = false) =
            endedWithoutOpening(frame, video, error, live, endMs)
        assertTrue(ended(500L))
        assertTrue(ended(0L))
        assertTrue(ended(500L, frame = false))
        assertTrue(ended(60_000L, frame = false))
        // Notices of a debrid service, films, sound without a picture and a resume at the very end stay as they were.
        assertFalse(ended(20_000L))
        assertFalse(ended(2_400_000L))
        assertFalse(ended(60_000L, frame = false, video = false))
        assertFalse(ended(2_400_000L, frame = false))
        assertFalse(ended(500L, error = true))
        assertFalse(ended(500L, live = true))
    }

    @Test
    fun `resuming a broken file does not hide that it never opened`() {
        assertEquals(24L, reachedEndMs(durationMs = 24L, positionMs = 61_231L))
        assertEquals(61_231L, reachedEndMs(durationMs = -1L, positionMs = 61_231L))
    }

    @Test
    fun `an episode of unknown length that played on did open`() {
        val end = reachedEndMs(durationMs = 0L, positionMs = 1_500_000L)
        assertFalse(endedWithoutOpening(true, true, false, false, end))
        assertTrue(endedWithoutOpening(false, false, false, false, reachedEndMs(durationMs = 0L, positionMs = -1L)))
    }

    @Test
    fun `a file of a few seconds is not asked about as another film`() {
        assertTrue(ShontiRuntimeMismatchPolicy.leavesToNextSource(42L, usingMpv = false))
        assertFalse(ShontiRuntimeMismatchPolicy.leavesToNextSource(42L, usingMpv = true))
        assertFalse(ShontiRuntimeMismatchPolicy.leavesToNextSource(60_000L, usingMpv = false))
        assertFalse(ShontiRuntimeMismatchPolicy.leavesToNextSource(0L, usingMpv = false))
    }
}
