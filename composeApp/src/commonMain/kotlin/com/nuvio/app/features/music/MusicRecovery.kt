package com.nuvio.app.features.music

import kotlinx.coroutines.delay

/**
 * When a song that was already playing breaks off (its link stopped being accepted, the network dropped, the
 * stream ended early), whether it gets a new link and carries on from where it was, instead of being skipped.
 * Few tries on purpose: every new link is another request to YouTube, which blocks a device that asks a lot.
 */
internal class MusicRecovery {
    private var song: String? = null
    private var tries = 0
    private var firstTryAt = 0L
    private var endedEarlyOnce = false

    /** Another song starts (or the same one from the beginning): its tries are counted afresh. */
    fun newSong(key: String) {
        song = key
        tries = 0
        endedEarlyOnce = false
    }

    /** The song failed mid-way. True: look its link up again. At most [MAX_TRIES] in [WINDOW_MS]. */
    fun shouldRetry(key: String, nowMs: Long): Boolean {
        if (key != song) newSong(key)
        if (tries == 0 || nowMs - firstTryAt !in 0 until WINDOW_MS) {
            tries = 0
            firstTryAt = nowMs
        }
        if (tries >= MAX_TRIES) return false
        tries++
        return true
    }

    /**
     * The player says the song ended at [positionMs]. True: that is well short of its length ([fileMs] when the
     * file says it, else [listedMs] from the song list), so the stream was cut. Once for each song: a list can be
     * wrong about a song's length, and then its real end must move on to the next one. The new link is still
     * counted by [shouldRetry].
     */
    fun endedEarly(key: String, positionMs: Long, fileMs: Long, listedMs: Long): Boolean {
        if (key != song) newSong(key)
        val length = if (fileMs > 0) fileMs else listedMs
        if (endedEarlyOnce || length <= 0 || positionMs <= 0 || length - positionMs < EARLY_MS) return false
        endedEarlyOnce = true
        return true
    }

    /** The wait before asking for a new link: none the first time, then a little, for a network coming back. */
    fun delayMs(): Long = if (tries <= 1) 0L else SECOND_TRY_DELAY_MS

    companion object {
        const val MAX_TRIES = 2
        const val WINDOW_MS = 10 * 60_000L
        const val EARLY_MS = 15_000L
        const val SECOND_TRY_DELAY_MS = 5_000L
    }
}

internal sealed interface MusicLink {
    data class Found(val url: String) : MusicLink

    /** There is a network, and still no link. */
    data object None : MusicLink

    /** The network didn't come back while waiting for it. */
    data object Offline : MusicLink
}

/**
 * Looks up a song's link. Without a network the song waits for it, however many tries that takes, and only a
 * look-up that failed with a working network counts as a try ([mayTryAgain]).
 * [songBroke]: it was already playing, so the network is checked before the first look-up too.
 */
internal suspend fun findMusicLink(
    songBroke: Boolean,
    isOnline: suspend () -> Boolean,
    mayTryAgain: () -> Boolean,
    delayMs: () -> Long,
    onWaiting: (Boolean) -> Unit,
    lookUp: suspend () -> String?,
): MusicLink {
    var checkFirst = songBroke
    while (true) {
        if (checkFirst) {
            if (isOnline()) {
                if (!mayTryAgain()) return MusicLink.None
                delay(delayMs())
            } else {
                onWaiting(true)
                var waits = 0
                do {
                    if (waits++ >= MAX_OFFLINE_CHECKS) return MusicLink.Offline
                    delay(OFFLINE_CHECK_MS)
                } while (!isOnline())
                onWaiting(false)
            }
        }
        checkFirst = true
        lookUp()?.let { return MusicLink.Found(it) }
    }
}

internal const val OFFLINE_CHECK_MS = 3_000L

/** At least 10 minutes. After that the song stays where it is, and Play carries on from there. */
internal const val MAX_OFFLINE_CHECKS = 200
