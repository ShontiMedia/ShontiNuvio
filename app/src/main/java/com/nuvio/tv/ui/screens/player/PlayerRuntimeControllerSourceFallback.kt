package com.nuvio.tv.ui.screens.player

import android.util.Log
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.DirectDebridPlayableResult
import com.nuvio.tv.core.player.FailedSources
import com.nuvio.tv.core.player.SourceTraces
import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.core.usenet.UsenetSidecar
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

private const val SOURCE_FALLBACK_POLL_COUNT = 30
private const val SOURCE_FALLBACK_POLL_INTERVAL_MS = 500L

/**
 * Treats a source that shows no first frame within the configured start-up time as failed, so it
 * falls back to the next matching source. It has an effect only where that fallback applies. It
 * runs for both engines; the mpv startup watchdog keeps its own limits, so whichever fires first
 * starts the fallback.
 */
internal fun PlayerRuntimeController.scheduleSourceStartupTimeout() {
    scheduleLiveTvEngineFailover()
    sourceStartupTimeoutJob?.cancel()
    val url = currentStreamUrl
    sourceStartupTimeoutJob = scope.launch {
        val timeoutSeconds = streamAutoPlayFallbackStartupTimeoutSeconds
        delay(timeoutSeconds * 1_000L)
        if (hasRenderedFirstFrame || currentStreamUrl != url) return@launch
        if (_uiState.value.error != null || isInBackground) return@launch
        // Shonti: a source picked by hand may simply be slow; it falls back only on a real error.
        if (url != autoSelectedSourceUrl) return@launch
        // The last source allowed keeps loading, as it would without the fallback.
        if (sourceFallbackAttempts >= streamAutoPlayFallbackMaxSources) return@launch
        val message = context.getString(R.string.player_error_source_startup_timeout, timeoutSeconds)
        if (tryFallbackToNextSourceAfterError(message)) {
            Log.w(PlayerRuntimeController.TAG, "Source showed no first frame in ${timeoutSeconds}s, falling back")
        }
    }
}

/**
 * Starts the fallback over for a stream that replaced the playing one in place, such as the next
 * episode. Only a stream auto source selection picked falls back, [autoSelection] then holds the
 * sources tried before it, and the count belongs to the episode the sources were tried for.
 */
internal fun PlayerRuntimeController.restartSourceFallback(
    playbackUrl: String,
    autoSelection: SourceFallbackHandoff.TriedSources?
) {
    sourceFallbackJob?.cancel()
    sourceFallbackExhaustedUrl = null
    manualPickedSourceUrl = null
    autoSelectedSourceUrl = playbackUrl.takeIf { url ->
        autoSelection != null && url.isNotBlank() && !url.startsWith("torrent://")
    }
    sourceFallbackAttempts = autoSelection?.attempts ?: 0
    sourceFallbackTriedKeys.clear()
    autoSelection?.let { tried -> sourceFallbackTriedKeys += tried.keys }
}

/**
 * Shonti: the file ended as soon as it started (see [endedWithoutOpening]), which left the loading screen up for
 * good. The next source is tried at once, or the error says what happened.
 */
internal fun PlayerRuntimeController.handleSourceNeverOpened() {
    val message = context.getString(R.string.player_error_file_did_not_open)
    Log.w(PlayerRuntimeController.TAG, "Source ended without opening: firstFrame=$hasRenderedFirstFrame")
    if (autoSourceRecovery?.failDefinitively(message) == true) return
    if (tryNextStream(message)) return
    cancelFirstFrameWatchdog()
    if (tryFallbackToNextSourceAfterError(message, neverOpened = true)) return
    cancelNextEpisodeAutoPlayOnFatalError()
    _uiState.update {
        it.copy(
            error = message,
            showSwitchToMpvErrorAction = !clearKeysNeedExoPlayer,
            isPlaying = false,
            isBuffering = false,
            showControls = false,
            showLoadingOverlay = false,
            showPauseOverlay = false,
            playbackEnded = false,
            postPlayMode = null
        )
    }
}

/** Shows [errorMessage] as the playback error unless the next matching source is tried instead. */
internal fun PlayerRuntimeController.showErrorUnlessSourceFallback(errorMessage: String) {
    if (tryFallbackToNextSourceAfterError(errorMessage)) return
    if (autoSourceRecovery?.failDefinitively(errorMessage) == true) return
    _uiState.update {
        it.copy(
            error = errorMessage,
            isBuffering = false,
            showLoadingOverlay = false,
            showPauseOverlay = false
        )
    }
}

/**
 * When the auto-selected source fails before playback starts, quietly plays the next source that
 * auto source selection would pick, up to the configured number of further sources. It never
 * applies to a source the user picked, and it excludes the engine switch on error.
 *
 * [neverOpened]: a frame may have shown, but the file ended with it.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerRuntimeController.tryFallbackToNextSourceAfterError(
    errorMessage: String,
    neverOpened: Boolean = false,
    onFallbackFailure: (() -> Unit)? = null
): Boolean {
    if (currentStreamUrl == sourceFallbackExhaustedUrl) return false
    rememberFailedSource(neverOpened)
    if (!streamAutoPlayFallbackActive || autoSwitchInternalPlayerOnErrorEnabled) return false
    if (!neverOpened && hasRenderedFirstFrame && !tunneledFirstFrameAssumed) return false
    val failedUrl = currentStreamUrl
    if (failedUrl.isBlank() || (failedUrl != autoSelectedSourceUrl && failedUrl != manualPickedSourceUrl)) return false
    if (sourceFallbackJob?.isActive == true) return true
    if (sourceFallbackAttempts >= streamAutoPlayFallbackMaxSources) {
        // The last source tried was saved for reuse when it started playing, but it failed.
        streamCacheKey?.let { key -> scope.launch { streamLinkCacheDataStore.remove(key) } }
        return false
    }
    val expectedVideoId = currentVideoId
    val videoId = expectedVideoId ?: contentId ?: return false

    val state = _uiState.value
    val failedAddonName = currentAddonName
    val failedInfoHash = state.currentStreamInfoHash ?: navigationArgs.infoHash
    sourceFallbackTriedKeys += "url:$failedUrl"
    val season = currentSeason
    val episode = currentEpisode

    // Something else plays by now: another source or episode, or this source after all.
    fun replaced() = currentStreamUrl != failedUrl || currentVideoId != expectedVideoId ||
        (hasRenderedFirstFrame && !neverOpened)

    sourceFallbackJob = scope.launch {
        showRecoveryOverlay()
        _uiState.update { it.copy(loadingMessage = context.getString(R.string.shonti_next_source_switching)) }
        // Joins the shared source search, so results the stream screen already found are reused.
        loadSourceStreams(forceRefresh = false)
        val settings = playerSettingsDataStore.playerSettings.first()
        val installedAddonNames = streamAddonsFor(videoId).map { it.displayName }.toSet()

        var polls = 0
        while (sourceFallbackAttempts < streamAutoPlayFallbackMaxSources) {
            val sources = _uiState.value
            if (replaced()) return@launch
            val next = com.nuvio.tv.core.streams.ranking.RankedRegexWork.run(
                enabled = settings.streamAutoPlayRankedRegex.isNotEmpty()
            ) { checkpoint ->
                nextSourceFallbackCandidate(
                    streams = sources.sourceAllStreams,
                    settings = settings,
                    installedAddonNames = installedAddonNames,
                    triedKeys = sourceFallbackTriedKeys,
                    failedAddonName = failedAddonName,
                    failedInfoHash = failedInfoHash,
                    rankedRegexCheckCancelled = checkpoint
                )
            }

            if (next == null) {
                val searchDone = !sources.isLoadingSourceStreams &&
                    (sources.sourceAllStreams.isNotEmpty() || sources.sourceStreamsError != null)
                if (searchDone || polls >= SOURCE_FALLBACK_POLL_COUNT) break
                delay(SOURCE_FALLBACK_POLL_INTERVAL_MS)
                polls++
                continue
            }
            sourceFallbackTriedKeys += next.sourceFallbackKey()

            val playable = (directDebridResolver.resolveToPlayableStream(next, season, episode)
                as? DirectDebridPlayableResult.Success)?.stream
            val url = playable?.getStreamUrl()
            // A source without any link (a torrent here) was never tried, so it does not use up one of the tries.
            // One that a debrid service could not open does: it was asked, and that takes time.
            if (playable == null || !url.isNullOrBlank()) sourceFallbackAttempts++
            if (playable == null || url.isNullOrBlank() || url == failedUrl) {
                Log.d(PlayerRuntimeController.TAG, "Fallback source from ${next.addonName} has no playable link, trying the next one")
                continue
            }
            Log.i(
                PlayerRuntimeController.TAG,
                "Source failed to start, falling back to ${playable.name ?: playable.addonName} from ${playable.addonName}"
            )
            if (replaced()) return@launch
            switchToSourceStream(playable)
            autoSelectedSourceUrl = currentStreamUrl
            sourceFallbackTriedKeys += "url:$currentStreamUrl"
            return@launch
        }

        if (replaced()) return@launch
        // Resume the original engine/audio/server recovery once, without restarting this search.
        sourceFallbackExhaustedUrl = failedUrl
        // A failed last source must not remain the saved link when legacy recovery resumes.
        streamCacheKey?.let { streamLinkCacheDataStore.remove(it) }
        if (replaced()) return@launch
        if (onFallbackFailure != null) {
            yield() // Release the initiating handler's re-entry guard before continuing it.
            if (replaced()) return@launch
            onFallbackFailure()
            return@launch
        }
        if (autoSourceRecovery?.failDefinitively(errorMessage) == true) return@launch
        _uiState.update {
            it.copy(
                error = errorMessage,
                isBuffering = false,
                showLoadingOverlay = false,
                showPauseOverlay = false
            )
        }
    }
    return true
}

/** Shonti: auto-play and "best for this screen" leave a source that gave no picture for last; [recordPlayedRelease] undoes it. */
private fun PlayerRuntimeController.rememberFailedSource(neverOpened: Boolean) {
    if (!neverOpened && hasRenderedFirstFrame && !tunneledFirstFrameAssumed) return
    val url = currentStreamUrl
    // Usenet has its own memory (UnplayableReleases); a Live TV channel is not a release.
    if (isInBackground || url.isBlank() || UsenetSidecar.isSessionUrl(url)) return
    if (com.nuvio.tv.reshaped.livetv.LiveTvPlaybackRegistry.isLiveTv(url)) return
    if (FailedSources.isOnline(context)) FailedSources.record(playingSourceTraces())
}

internal fun PlayerRuntimeController.playingSourceTraces(): SourceTraces {
    val state = _uiState.value
    return SourceTraces(
        addonName = currentAddonName,
        name = state.currentStreamName ?: currentAddonName,
        infoHash = state.currentStreamInfoHash,
        filename = currentFilename,
        url = currentStreamUrl,
        description = currentStreamDescription
    )
}

/**
 * The best stream auto source selection would pick from [streams], leaving out the sources
 * already tried and other copies of the torrent that failed.
 */
internal fun nextSourceFallbackCandidate(
    streams: List<Stream>,
    settings: PlayerSettings,
    installedAddonNames: Set<String>,
    triedKeys: Set<String>,
    failedAddonName: String?,
    failedInfoHash: String?,
    rankedRegexCheckCancelled: () -> Unit = {}
): Stream? {
    val untried = streams.filterNot { stream ->
        stream.sourceFallbackKey() in triedKeys ||
            (failedInfoHash != null && stream.addonName == failedAddonName &&
                stream.getEffectiveInfoHash().equals(failedInfoHash, ignoreCase = true))
    }
    // Shonti: cached debrid first, Telegram last. A source picked by hand (manual mode) falls back
    // in list order, the same way "first source" does.
    val manual = settings.streamAutoPlayMode == com.nuvio.tv.data.local.StreamAutoPlayMode.MANUAL
    val mode = if (manual) com.nuvio.tv.data.local.StreamAutoPlayMode.FIRST_STREAM else settings.streamAutoPlayMode
    // One that did not open lately (or an add-on's message) waits until every tier has been tried, and so does a
    // cinema recording or a sample until every better source has been.
    val (last, usable) = untried.partition(StreamAutoPlaySelector::isLastChoice)
    val (poor, good) = usable.partition(com.nuvio.tv.shonti.ShontiAutoPlayGuard::isPoorCopy)
    val tiers = listOf(good, poor, last).flatMap(com.nuvio.tv.shonti.ShontiSourceTiers::split)
    for (tier in tiers) {
        if (tier.isEmpty()) continue
        val picked = StreamAutoPlaySelector.selectAutoPlayStream(
            streams = tier,
            mode = mode,
            regexPattern = settings.streamAutoPlayRegex,
            // Hand-picked sources were not limited by the auto-play scope, so their fallback is not.
            source = if (manual) com.nuvio.tv.data.local.StreamAutoPlaySource.ALL_SOURCES else settings.streamAutoPlaySource,
            installedAddonNames = installedAddonNames,
            selectedAddons = if (manual) emptySet() else settings.streamAutoPlaySelectedAddons,
            selectedPlugins = if (manual) emptySet() else settings.streamAutoPlaySelectedPlugins,
            rankedRegexPatterns = if (manual) emptyList() else settings.streamAutoPlayRankedRegex,
            rankedRegexCheckCancelled = rankedRegexCheckCancelled,
            bingeKeepsFilters = true
        )
        if (picked != null) return picked
    }
    return null
}

/** Identifies a source across fresh, prepared and resolved copies of the same stream. */
internal fun Stream.sourceFallbackKey(): String =
    getEffectiveInfoHash()?.lowercase()?.let { hash -> "torrent:$addonName:$hash:${getEffectiveFileIdx() ?: -1}" }
        ?: getStreamUrl()?.let { url -> "url:$url" }
        ?: "meta:$addonName:${name.orEmpty()}:${description.orEmpty()}"

private const val LIVE_TV_FIRST_FRAME_TIMEOUT_MS = 10_000L

/**
 * Live TV: some IPTV providers cut their HLS/TS segments mid-packet, so ExoPlayer drops each
 * segment's first PES packet (logcat "PesReader: Unexpected start code prefix") and never shows a
 * first frame. Nothing fails, so the channel sits on "Starting" forever, while mpv (and iPhone's
 * player) play it. A Live TV channel that shows no first frame within 10 s on ExoPlayer moves to
 * mpv once, whatever the "switch player on error" setting says.
 */
private fun PlayerRuntimeController.scheduleLiveTvEngineFailover() {
    liveTvEngineFailoverJob?.cancel()
    val url = currentStreamUrl
    if (!com.nuvio.tv.reshaped.livetv.LiveTvPlaybackRegistry.isLiveTv(url)) return
    liveTvEngineFailoverJob = scope.launch {
        delay(LIVE_TV_FIRST_FRAME_TIMEOUT_MS)
        if (hasRenderedFirstFrame || currentStreamUrl != url || isInBackground) return@launch
        if (isUsingMpvEngine() || _uiState.value.error != null) return@launch
        Log.w(PlayerRuntimeController.TAG, "Live TV channel showed no first frame in 10s on ExoPlayer, switching to mpv")
        maybeAutoSwitchInternalPlayerOnStartupError(
            detailedError = "Live TV: no first frame in ${LIVE_TV_FIRST_FRAME_TIMEOUT_MS / 1000}s",
            allowEngineFailover = true,
            ignoreSetting = true,
        )
    }
}
