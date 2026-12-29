package com.nuvio.app.features.music

/**
 * The song after the playing one, looked up while there is still time, so that it starts at once. One look-up for
 * each next song on purpose: every one is a request to YouTube, which blocks a device that asks a lot. When it
 * finds nothing, the song is simply looked up when its turn comes.
 */
internal class MusicNextUp {
    data class Ready(val song: String, val url: String, val youtubeId: String?, val atMs: Long)

    private var ready: Ready? = null
    /** The song that was asked for already, found or not. */
    private var asked: String? = null
    private var refusedSong: String? = null
    private var notBefore = Long.MIN_VALUE

    /**
     * Whether to look [song] up now: the playing one is on for a while (someone skipping through a list asks for
     * nothing extra), and it is all loaded, has played for long enough
     * to have a good start (a slow network, or a player that can't tell), or is close to its end.
     */
    fun shouldAsk(song: String, positionMs: Long, durationMs: Long, loadedToEnd: Boolean, nowMs: Long): Boolean {
        if (song == asked && (ready == null || readyFor(song, nowMs) != null)) return false
        if (nowMs < notBefore || positionMs < SETTLED_MS) return false
        return loadedToEnd || positionMs >= GOOD_START_MS || (durationMs > 0 && durationMs - positionMs <= NEAR_END_MS)
    }

    fun asking(song: String) {
        asked = song
        ready = null
    }

    fun found(song: String, url: String, youtubeId: String?, nowMs: Long) {
        if (song == asked) ready = Ready(song, url, youtubeId, nowMs)
    }

    /** There was no network to ask with: that doesn't count, try again in a while. */
    fun offline(song: String, nowMs: Long) {
        if (song != asked) return
        asked = null
        notBefore = nowMs + OFFLINE_WAIT_MS
    }

    /** YouTube refused for now: one more try, after a good while. */
    fun refused(song: String, nowMs: Long) {
        if (song != asked || song == refusedSong) return
        refusedSong = song
        asked = null
        notBefore = nowMs + REFUSED_WAIT_MS
    }

    fun readyFor(song: String, nowMs: Long): Ready? =
        ready?.takeIf { it.song == song && nowMs - it.atMs < GOOD_FOR_MS }

    /** Another song starts: what was found for it, once. Anything else is forgotten. */
    fun take(song: String, nowMs: Long): Ready? = readyFor(song, nowMs).also { clear() }

    fun clear() {
        ready = null
        asked = null
        refusedSong = null
        notBefore = Long.MIN_VALUE
    }

    companion object {
        const val SETTLED_MS = 10_000L
        const val GOOD_START_MS = 45_000L
        const val NEAR_END_MS = 30_000L
        const val OFFLINE_WAIT_MS = 15_000L
        const val REFUSED_WAIT_MS = 65_000L
        /** Links last for hours, but a song can stay paused for long too. */
        const val GOOD_FOR_MS = 60 * 60_000L
    }
}
