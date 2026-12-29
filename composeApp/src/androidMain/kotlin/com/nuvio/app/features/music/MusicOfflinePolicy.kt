package com.nuvio.app.features.music

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * While the device has no network, the song keeps trying to load and waits in place instead of failing: the
 * player stays alive in the background and carries on from the same second. With a network, or after [MAX_WAIT_MS],
 * errors go the usual way ([MusicPlayer] then gets a new link).
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class MusicOfflinePolicy(
    private val isOffline: () -> Boolean,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) : DefaultLoadErrorHandlingPolicy() {
    // Asked on the playback thread, [isWaiting] on the main one.
    @Volatile private var offlineSince = NEVER
    @Volatile private var lastOffline = NEVER
    private var checkedAt = NEVER

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val usual = super.getRetryDelayMsFor(loadErrorInfo)
        val refused = (loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode in REFUSED
        // A refused link stays refused: straight to a new one, instead of seconds of silence.
        if (refused) return C.TIME_UNSET
        // The server answered, or the file can't be read: not a matter of waiting.
        if (usual == C.TIME_UNSET || loadErrorInfo.exception is HttpDataSource.InvalidResponseCodeException) return usual
        return if (waitItOut()) RETRY_MS else usual
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        if (waitItOut()) Int.MAX_VALUE else super.getMinimumLoadableRetryCount(dataType)

    /** Offline, or only just back: the next try is still on its way. */
    fun isWaiting(): Boolean = offlineSince != NEVER && nowMs() - lastOffline < BACK_ONLINE_MS

    private fun waitItOut(): Boolean {
        val now = nowMs()
        // The player asks many times a second while it has nothing to play.
        if (checkedAt == NEVER || now - checkedAt >= CHECK_EVERY_MS) {
            checkedAt = now
            if (isOffline()) {
                if (!isWaiting()) offlineSince = now
                lastOffline = now
            } else if (!isWaiting()) {
                offlineSince = NEVER
            }
        }
        return isWaiting() && now - offlineSince < MAX_WAIT_MS
    }

    companion object {
        private const val NEVER = -1L
        private val REFUSED = listOf(403, 404, 410)
        const val CHECK_EVERY_MS = 500L
        const val RETRY_MS = 2_000L
        const val BACK_ONLINE_MS = 10_000L
        const val MAX_WAIT_MS = 10 * 60_000L

        fun of(context: Context): MusicOfflinePolicy {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            return MusicOfflinePolicy(isOffline = { manager != null && runCatching { manager.activeNetwork == null }.getOrDefault(false) })
        }
    }
}
