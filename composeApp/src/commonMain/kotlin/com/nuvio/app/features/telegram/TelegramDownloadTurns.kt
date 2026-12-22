package com.nuvio.app.features.telegram

import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/** The three TDLib calls a streamed file needs, so the turn-taking below can be tested without TDLib. */
internal interface TelegramFileDownload {
    /** Bytes ready on disk from [offset] on, whichever download brought them. */
    suspend fun readyFrom(offset: Long): Long
    /** Points the file's one download at [offset]. TDLib drops the position it was working on before. */
    suspend fun download(offset: Long, window: Long)
    /** Called with the turn held, before a new download starts. */
    suspend fun beforeDownload(offset: Long, limit: Int) {}
}

/**
 * ShontiNuvio (same as the TV app): TDLib downloads a file from one position at a time: asking for another position moves the download.
 * Playback, the seek-bar thumbnails and the subtitle sync read different parts of the same file, so they kept moving
 * it away from each other, and each took the other's progress for its own. That slowed playback down and could cut an
 * answer short. Here the readers of one file take turns, and each one checks the bytes at its own position.
 */
internal class TelegramDownloadTurns(
    private val pollMs: Long = 100L,
    private val timeoutMs: Long = 30_000L,
    /** A slow reader gives the next one a turn after this long. What it has downloaded so far stays on disk. */
    private val turnMs: Long = 5_000L,
) {
    private val turn = Mutex()
    private val waiting = atomic(0)

    /** True once [limit] bytes from [offset] are on disk. [window]: how far ahead to keep downloading. */
    suspend fun awaitReady(file: TelegramFileDownload, offset: Long, limit: Int, window: Long): Boolean {
        if (file.readyFrom(offset) >= limit) {
            // Already here: keep the download running ahead, unless another reader needs it now.
            if (window > limit && turn.tryLock()) {
                try { file.download(offset, window) } finally { turn.unlock() }
            }
            return true
        }
        return withTimeoutOrNull(timeoutMs) {
            while (!takeTurn(file, offset, limit, window)) { /* queue again behind the others */ }
            true
        } ?: false
    }

    /** False = the turn went to a waiting reader before the bytes were complete. */
    private suspend fun takeTurn(file: TelegramFileDownload, offset: Long, limit: Int, window: Long): Boolean {
        waiting.incrementAndGet()
        try { turn.lock() } finally { waiting.decrementAndGet() }
        try {
            if (file.readyFrom(offset) >= limit) return true
            file.beforeDownload(offset, limit)
            file.download(offset, window)
            var heldMs = 0L
            while (true) {
                if (file.readyFrom(offset) >= limit) return true
                if (heldMs >= turnMs && waiting.value > 0) return false
                delay(pollMs)
                heldMs += pollMs
            }
        } finally {
            turn.unlock()
        }
    }
}

/** One [TelegramDownloadTurns] per streamed file, shared by all its readers. */
internal class TelegramFileTurns(private val pollMs: Long, private val timeoutMs: Long) {
    private val lock = SynchronizedObject()
    private val byFile = HashMap<Int, TelegramDownloadTurns>()

    fun of(fileId: Int): TelegramDownloadTurns = synchronized(lock) {
        byFile.getOrPut(fileId) { TelegramDownloadTurns(pollMs, timeoutMs) }
    }
}
