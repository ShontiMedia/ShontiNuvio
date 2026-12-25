package com.nuvio.tv.ui.screens.player

import kotlin.math.ceil

/** Real time left until the video ends at [playbackSpeed], or null while the duration is unknown. */
internal fun remainingPlaybackMs(positionMs: Long, durationMs: Long, playbackSpeed: Float): Long? {
    if (durationMs <= 0L) return null
    val speed = playbackSpeed.takeIf { it > 0f } ?: 1f
    val remainingMediaMs = (durationMs - positionMs).coerceIn(0L, durationMs)
    return ceil(remainingMediaMs / speed.toDouble()).toLong()
}
