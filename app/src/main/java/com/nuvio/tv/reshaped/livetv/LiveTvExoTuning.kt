package com.nuvio.tv.reshaped.livetv

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl


/**
 * ExoPlayer settings for Live TV channels, after ARVIO's (ProdigyV21/ARVIO, LiveTvScreen.kt).
 *
 * The movie buffer let a channel collect minutes of stream: on the living-room TV a Sport 5
 * channel that played for 40 minutes held 9 minutes of buffer, fell 9 minutes behind the
 * broadcast and dropped to a few frames a second. A live channel only needs a short safety
 * window, starts after one second of data, and plays at exactly 1.0 (no speed nudging).
 */
@OptIn(UnstableApi::class)
object LiveTvExoTuning {
    const val MIN_BUFFER_MS = 15_000
    const val MAX_BUFFER_MS = 30_000
    const val BUFFER_FOR_PLAYBACK_MS = 1_000
    const val BUFFER_AFTER_REBUFFER_MS = 2_500
    const val BACK_BUFFER_MS = 5_000

    fun loadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(MIN_BUFFER_MS, MAX_BUFFER_MS, BUFFER_FOR_PLAYBACK_MS, BUFFER_AFTER_REBUFFER_MS)
        // Time decides. With ARVIO's fixed 32 MB byte target a channel stayed black in ExoPlayer
        // on the living-room TV (build 126); this checks whether the byte target was the cause.
        .setPrioritizeTimeOverSizeThresholds(true)
        .setBackBuffer(BACK_BUFFER_MS, true)
        .build()

    /** Plays at the broadcast's own pace and respects the manifest's live offset. */
    fun liveConfiguration(): MediaItem.LiveConfiguration = MediaItem.LiveConfiguration.Builder()
        .setMinPlaybackSpeed(1.0f)
        .setMaxPlaybackSpeed(1.0f)
        .build()
}
