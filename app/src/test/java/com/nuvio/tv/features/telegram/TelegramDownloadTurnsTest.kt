package com.nuvio.tv.features.telegram

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TelegramDownloadTurnsTest {
    private val mb = 1024 * 1024

    /** One download position per file, like TDLib: a new position stops the one before it. */
    private class FakeFile(private val scope: TestScope, private val bytesPerTick: Int) : TelegramFileDownload {
        private val part = 64 * 1024
        private val parts = HashSet<Long>()
        private var position = 0L
        private var stopAt = 0L
        val starts = ArrayList<Pair<Long, Long>>()

        override suspend fun readyFrom(offset: Long): Long {
            var p = offset / part
            while (p in parts) p++
            return (p * part - offset).coerceAtLeast(0L)
        }

        override suspend fun download(offset: Long, window: Long) {
            starts += offset to window
            position = offset / part
            stopAt = offset + window
        }

        fun run() = scope.backgroundScope.launch {
            while (true) {
                delay(50)
                repeat(bytesPerTick / part) {
                    while (position in parts) position++
                    if (position * part < stopAt) parts += position++
                }
            }
        }
    }

    @Test
    fun thumbnailsGetTheirBytesWhilePlaybackKeepsLoading() = runTest {
        val file = FakeFile(this, bytesPerTick = 256 * 1024).also { it.run() }
        val turns = TelegramDownloadTurns()
        val playback = async {
            (0 until 20).all { turns.awaitReady(file, it * 2L * mb, 2 * mb, 20L * mb) }
        }
        val thumbnails = async {
            (0 until 10).all { turns.awaitReady(file, 500L * mb + it * 30L * mb, 300 * 1024, 300L * 1024) }
        }
        assertTrue(thumbnails.await())
        assertTrue(playback.await())
        // Every thumbnail asked for its own bytes only, not for playback's read-ahead.
        assertTrue(file.starts.filter { it.first >= 500L * mb }.all { it.second == 300L * 1024 })
        assertEquals(10, file.starts.count { it.first >= 500L * mb })
    }

    @Test
    fun aSlowReaderLetsTheOthersIn() = runTest {
        // 2 MB takes about 13 s here, longer than one turn.
        val file = FakeFile(this, bytesPerTick = 64 * 1024).also { it.run() }
        val turns = TelegramDownloadTurns(turnMs = 500)
        val slow = async { turns.awaitReady(file, 0, 8 * mb, 20L * mb) }
        delay(100)
        assertTrue(turns.awaitReady(file, 100L * mb, 64 * 1024, 64L * 1024))
        assertTrue(currentTime < 2_000)
        assertTrue(slow.await())
    }

    @Test
    fun bytesOnDiskNeedNoTurn() = runTest {
        val file = FakeFile(this, bytesPerTick = 1024 * 1024).also { it.run() }
        val turns = TelegramDownloadTurns()
        assertTrue(turns.awaitReady(file, 0, 2 * mb, 2L * mb))
        val before = file.starts.size
        assertTrue(turns.awaitReady(file, 0, 1 * mb, 1L * mb))
        assertEquals(before, file.starts.size)
    }

    @Test
    fun aDeadDownloadTimesOut() = runTest {
        val file = FakeFile(this, bytesPerTick = 0)
        assertFalse(TelegramDownloadTurns(timeoutMs = 3_000).awaitReady(file, 0, mb, mb.toLong()))
        assertEquals(3_000L, currentTime)
    }
}
