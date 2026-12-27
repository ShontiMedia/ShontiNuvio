package com.nuvio.tv.ui.screens.detail

import android.util.Log
import com.nuvio.tv.core.device.DeviceMemoryTier
import com.nuvio.tv.core.streams.PlaybackAvailability
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ShontiNuvio: starts the source search while the viewer is still on the details page, so the
 * sources screen finds it running or done. The search is the one Play would start (same key in the
 * repository's session cache), so it is never paid for twice.
 */
@Singleton
class DetailSourcePrefetcher internal constructor(
    private val streamRepository: StreamRepository,
    private val nowMs: () -> Long,
    private val lowRam: () -> Boolean
) {
    @Inject
    constructor(streamRepository: StreamRepository) :
        this(streamRepository, android.os.SystemClock::elapsedRealtime, { DeviceMemoryTier.isLowRam })

    private val started = ArrayDeque<Long>()

    internal suspend fun prefetch(target: DetailPrefetchTarget) {
        if (lowRam()) return
        try {
            val held = with(target) { streamRepository.getCachedStreamsFromAllAddons(type, videoId, season, episode) }
            if (held != null || !reserve()) return
            Log.i(TAG, "source search started from the details page")
            // The first value only says the search began; it goes on in the repository's own scope.
            with(target) {
                streamRepository.getStreamsFromAllAddons(type, videoId, season, episode, contentId = contentId).first()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "source prefetch failed: ${e.javaClass.simpleName}")
        }
    }

    /** Going through many pages must not flood the add-ons, the debrid service or the viewer's Telegram. */
    @Synchronized
    private fun reserve(): Boolean {
        val now = nowMs()
        while (started.isNotEmpty() && now - started.first() >= WINDOW_MS) started.removeFirst()
        if (started.size >= MAX_PER_WINDOW) return false
        started.addLast(now)
        return true
    }

    companion object {
        private const val TAG = "DetailSourcePrefetch"

        /** Only a page the viewer stays on starts a search. */
        const val DWELL_MS = 2_000L
        internal const val MAX_PER_WINDOW = 5
        internal const val WINDOW_MS = 5 * 60 * 1_000L
    }
}

internal data class DetailPrefetchTarget(
    val type: String,
    val videoId: String,
    val contentId: String,
    val season: Int?,
    val episode: Int?
)

/**
 * What the page's Play button would search for, or null when a search ahead does not fit: live
 * channels, the viewer's media server, episodes that carry their own links, more on-device plugins than
 * the device runs lightly next to the trailer (the build's own repository lists one to about six) and built-in Usenet (its indexers count every search).
 */
internal fun detailPrefetchTarget(
    type: String,
    contentId: String,
    isSeries: Boolean,
    nextToWatchKnown: Boolean,
    video: Video?,
    availability: PlaybackAvailability,
    maxPlugins: Int = maxPrefetchPlugins(DeviceMemoryTier.isConstrained)
): DetailPrefetchTarget? {
    if (type.lowercase() !in PREFETCH_TYPES || !availability.isLoaded || availability.usenetReady) return null
    if (availability.scrapers.count { it.enabled && it.supportsType(type) } > maxPlugins) return null
    if (isSeries && (!nextToWatchKnown || video == null)) return null
    val videoId = video?.id ?: contentId
    if (ServerItemRef.isServerId(contentId) || ServerItemRef.isServerId(videoId)) return null
    if (video?.streams?.isNotEmpty() == true || !availability.canStream(type, videoId, contentId, video)) return null
    return DetailPrefetchTarget(type, videoId, contentId, video?.season, video?.episode)
}

/** 2GB boxes and below run at most two plugins ahead. */
internal fun maxPrefetchPlugins(constrained: Boolean): Int = if (constrained) 2 else 8

private val PREFETCH_TYPES = setOf("movie", "series", "anime")
