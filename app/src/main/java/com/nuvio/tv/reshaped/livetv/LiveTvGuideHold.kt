package com.nuvio.tv.reshaped.livetv

/**
 * Weak TVs: a guide due to be read again waits while a channel (or anything else in the player) is playing, so
 * reading it doesn't compete with the picture. Only while there is a guide to show meanwhile, and at most
 * [maxHoldMs]: a channel can stay on all day, and the guide still has to be brought up to date.
 */
internal class LiveTvGuideHold(private val maxHoldMs: Long = 60 * 60_000L) {
    private var heldSinceMs: Long? = null

    /** True: not now. Changing channel doesn't start the wait over; [finished] does. */
    fun holds(playing: Boolean, guideShown: Boolean, nowMs: Long): Boolean {
        if (!playing || !guideShown) return false
        val since = heldSinceMs?.takeIf { it <= nowMs } ?: nowMs.also { heldSinceMs = it }
        return nowMs - since < maxHoldMs
    }

    /** The guide was read: the next time it is due it can wait the full time again. */
    fun finished() {
        heldSinceMs = null
    }
}
