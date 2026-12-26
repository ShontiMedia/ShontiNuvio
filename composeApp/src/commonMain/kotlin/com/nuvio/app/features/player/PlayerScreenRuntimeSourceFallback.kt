package com.nuvio.app.features.player

import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.features.livetv.LIVE_TV_REPLAY_CONTENT_TYPE
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.streams.FailedSources
import com.nuvio.app.features.streams.SmartStreamRanking
import com.nuvio.app.features.streams.SmartStreamSettingsRepository
import com.nuvio.app.features.streams.currentSmartDeviceProfile
import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.streams.SourceTraces
import com.nuvio.app.features.streams.StreamAutoPlaySelector
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamAutoPlayMode
import com.nuvio.app.features.streams.StreamAutoPlaySource
import com.nuvio.app.shonti.ShontiSourceTiers
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.isIos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.app.shonti.heEn

private const val SOURCE_FALLBACK_POLL_COUNT = 30
private const val SOURCE_FALLBACK_POLL_INTERVAL_MS = 500L

/** Shonti: after this many failed sources of one add-on, the other add-ons go first. */
private const val SOURCE_FALLBACK_FAILURES_PER_ADDON = 2

/** Shonti: how long a hand-picked source, or its replacement, may take to start before another one is tried. */
internal const val HAND_PICKED_STARTUP_LIMIT_SECONDS = 30

/**
 * Shonti: only a remote server is given up on. Telegram, Usenet and torrents play through this device's own server,
 * which prepares the file at its own pace and reports its own errors.
 */
internal fun hasHandPickedStartupLimit(url: String): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return false
    val host = url.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':').lowercase()
    return host != "127.0.0.1" && host != "localhost"
}

private val log = Logger.withTag("PlayerSourceFallback")

/**
 * Plays [stream] at [url] in place of the current source. Before playback has started the
 * pending resume position is kept, otherwise playback continues from the current position.
 */
internal fun PlayerScreenRuntime.playReplacementSource(stream: StreamItem, url: String, videoId: String) {
    // Shonti: always kept for the "last played" mark; Reuse Last Link only decides auto-play.
    saveDirectStreamForReuse(stream, url, videoId, activeSeasonNumber, activeEpisodeNumber)
    if (activeSourceUrl == autoSelectedSourceUrl) autoSelectedSourceUrl = url
    // Shonti: the replacement of a source picked by hand can fail too; it then moves on the same way.
    if (activeSourceUrl == manualPickedSourceUrl) manualPickedSourceUrl = url
    if (initialLoadCompleted) {
        activeInitialPositionMs = playbackSnapshot.positionMs.coerceAtLeast(0L)
        activeInitialProgressFraction = null
    }
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = url
    activeSourceAudioUrl = null
    activeSourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
    activeSourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response)
    activeStreamType = stream.streamType
    activeSourceIdentityKey = stream.playerSourceIdentityKey() ?: activeSourceIdentityKey
    activeSourceFilename = stream.behaviorHints.filename
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeStreamFilename = streamPlaybackFilename(stream, url)
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, url)
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    showSourcesPanel = false
    controlsVisible = true
}

/** Shows [message] as the playback error unless the next matching source is tried instead. */
internal fun PlayerScreenRuntime.showErrorUnlessSourceFallback(message: String?) {
    if (tryNextUsenetReleaseAfterError(message)) return
    if (tryFallbackToNextSourceAfterError(message)) return
    errorMessage = message
    controlsVisible = !playerControlsLocked
}

/**
 * When the engine gave up on the Usenet release playing now, plays the next release of its
 * automatic Usenet fallback, from the current position. It applies to releases the user picked
 * too, and only while Automatic Usenet fallback is on.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerScreenRuntime.tryNextUsenetReleaseAfterError(message: String?): Boolean {
    if (usenetFallbackJob?.isActive == true) return true
    val failedUrl = activeSourceUrl
    if (!UsenetPlayback.failedForGood(failedUrl)) return false
    val session = usenetFallbackSession?.takeIf { it.ownsPlayback(failedUrl) }
        ?: UsenetPlayback.takeFallback(failedUrl)?.also { usenetFallbackSession = it }
        ?: return false
    if (!session.canFallbackFrom(failedUrl)) return false
    val videoId = activeVideoId ?: return false
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    session.playbackFailed()
    errorMessage = null

    usenetFallbackJob = scope.launch {
        val next = session.resolveNext { candidate, attempt ->
            NuvioToastController.show(UsenetPlayback.nextReleaseMessage(attempt, session.lastFailureReason))
            UsenetPlayback.prepare(candidate, season, episode)
        }
        // The user switched source or left meanwhile; that choice wins.
        if (activeSourceUrl != failedUrl || usenetFallbackSession !== session) return@launch
        val url = next?.playableDirectUrl
        if (next == null || url.isNullOrBlank()) {
            errorMessage = UsenetPlayback.exhaustedMessage(session, otherwise = message)
            controlsVisible = !playerControlsLocked
            return@launch
        }
        log.i { "Usenet release failed, falling back to the next release from ${next.addonName}" }
        playReplacementSource(next, url, videoId)
    }
    return true
}

/**
 * When the auto-selected source fails before playback starts, quietly plays the next source that
 * auto source selection would pick, up to the configured number of further sources. It never
 * applies to a source the user picked, and it excludes the engine switch on error.
 *
 * Shonti: with [slowStart] the source has not failed, it only takes long. The engine switch is left out (the server is
 * what doesn't answer), a source that starts meanwhile keeps playing, and without a replacement it goes on loading.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerScreenRuntime.tryFallbackToNextSourceAfterError(message: String?, slowStart: Boolean = false): Boolean {
    if (sourceFallbackJob?.isActive == true) {
        if (!slowStart) sourceFallbackPendingError = message
        return true
    }
    val settings = playerSettingsUiState
    // Shonti: with "switch engine on error" on (Android default), the other engine is tried first
    // for this source and the next source only after that.
    val otherEngineFirst = !slowStart && !isIos && settings.autoSwitchPlaybackEngineOnError && !engineFailoverDisarmed &&
        engineFailoverSourceIdentity != activePlaybackIdentity
    if (!slowStart && !otherEngineFirst) rememberFailedSource()
    if (!settings.streamAutoPlayFallbackActive || otherEngineFirst) return false
    if (initialLoadCompleted) return false
    val failedUrl = activeSourceUrl
    if (failedUrl.isBlank() || (failedUrl != autoSelectedSourceUrl && failedUrl != manualPickedSourceUrl)) return false
    if (sourceFallbackAttempts >= settings.streamAutoPlayFallbackMaxSources) return false
    val videoId = activeVideoId ?: return false

    activeStream?.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
    val failedInfoHash = activeStream?.p2pInfoHash ?: currentStreamInfoHash
    val failedAddonId = activeProviderAddonId
    if (sourceFallbackCountedUrl != failedUrl) {
        sourceFallbackCountedUrl = failedUrl
        countSourceFallbackFailure(failedAddonId)
    }
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    errorMessage = null
    sourceFallbackPendingError = null

    sourceFallbackJob = scope.launch {
        try {
            // Joins the shared source search, so results the stream screen already found are reused.
            PlayerStreamsRepository.loadSources(
                type = contentType ?: parentMetaType,
                parentMetaId = parentMetaId,
                videoId = videoId,
                season = season,
                episode = episode,
            )
            var polls = 0
            while (sourceFallbackAttempts < playerSettingsUiState.streamAutoPlayFallbackMaxSources) {
                val state = PlayerStreamsRepository.sourceState.value
                val next = nextSourceFallbackCandidate(
                    streams = state.groups.flatMap { it.streams }.filter { it.canReplaceFailedSource() },
                    settings = playerSettingsUiState,
                    triedKeys = sourceFallbackTriedKeys,
                    failedAddonId = failedAddonId,
                    failedInfoHash = failedInfoHash,
                    failuresByAddon = sourceFallbackFailuresByAddon,
                    isEpisode = season != null,
                )
                if (next == null) {
                    val searchDone = state.emptyStateReason != null || (!state.isAnyLoading && state.groups.isNotEmpty())
                    if (searchDone || polls >= SOURCE_FALLBACK_POLL_COUNT) break
                    delay(SOURCE_FALLBACK_POLL_INTERVAL_MS)
                    polls++
                    continue
                }
                next.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
                sourceFallbackAttempts++

                val playable = if (next.needsUsenetPreparation) {
                    try {
                        UsenetPlayback.prepare(next, season, episode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // The engine remembered a release that cannot play; the next one is tried.
                        null
                    }
                } else {
                    when (val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(next, season, episode)) {
                        is DirectDebridPlayableResult.Success -> resolved.stream
                        else -> null
                    }
                }
                val url = playable?.playableDirectUrl
                if (playable == null || url.isNullOrBlank() || url == failedUrl) {
                    log.d { "Fallback source from ${next.addonName} has no playable link, trying the next one" }
                    countSourceFallbackFailure(next.addonId)
                    continue
                }
                // It started after all, or the user moved on: that wins.
                if (slowStart && (initialLoadCompleted || activeSourceUrl != failedUrl)) return@launch
                log.i { "Source failed to start, falling back to ${playable.streamLabel} from ${playable.addonName}" }
                NuvioToastController.show(heEn("המקור לא עלה. עובר למקור הבא…", "Source didn't start. Moving to the next source…"))
                playReplacementSource(playable, url, videoId)
                return@launch
            }
        } finally {
            PlayerStreamsRepository.stopSourcesLoading()
        }
        // Nothing better than a slow source: let it go on loading, unless it failed meanwhile.
        if (slowStart && sourceFallbackPendingError == null) return@launch
        // The last source that failed may have been saved for reuse.
        removeFailedStreamFromCache()
        errorMessage = if (slowStart) sourceFallbackPendingError else message
        controlsVisible = !playerControlsLocked
    }
    return true
}

/** Shonti: a source that gave no picture is left for last in the next hours; [forgetFailedSource] undoes it. */
private fun PlayerScreenRuntime.rememberFailedSource() {
    val url = activeSourceUrl
    if (initialLoadCompleted || url.isBlank()) return
    // Usenet has its own memory; a Live TV channel is not a release; the user's own server is the user's to fix.
    if (UsenetPlayback.isEngineUrl(url) || ServerStreams.isServerSourceId(activeProviderAddonId)) return
    if (isLiveTvPlayback || contentType == LIVE_TV_REPLAY_CONTENT_TYPE) return
    // Without a connection nothing opens, which says nothing about the source.
    if (NetworkStatusRepository.uiState.value.isOfflineLike) return
    FailedSources.record(playingSourceTraces())
}

/** Shonti: the source plays after all. */
internal fun PlayerScreenRuntime.forgetFailedSource() = FailedSources.forget(playingSourceTraces())

private fun PlayerScreenRuntime.playingSourceTraces() = SourceTraces(
    addonName = activeProviderName,
    name = activeStreamTitle,
    infoHash = activeStream?.p2pInfoHash ?: currentStreamInfoHash,
    filename = activeSourceFilename,
    url = activeSourceUrl,
    description = activeStreamSubtitle,
)

private fun PlayerScreenRuntime.countSourceFallbackFailure(addonId: String?) {
    if (addonId == null) return
    sourceFallbackFailuresByAddon[addonId] = (sourceFallbackFailuresByAddon[addonId] ?: 0) + 1
}

/**
 * Shonti: whether the player can open this source in place of a failed one: it has a link, or one can be made from it.
 * Torrents without debrid have none. They took all the tries, so sources that do play were never reached (shonti.153).
 */
internal fun StreamItem.canReplaceFailedSource(
    resolvable: (StreamItem) -> Boolean = DirectDebridPlaybackResolver::shouldResolveToPlayableStream,
): Boolean = playableDirectUrl != null || needsUsenetPreparation || resolvable(this)

/**
 * The best stream auto source selection would pick from [streams], leaving out the sources
 * already tried and other copies of the torrent that failed.
 *
 * Shonti: an add-on whose server refuses one file usually refuses the rest too, and its sources used up all the
 * tries (shonti.161). After [SOURCE_FALLBACK_FAILURES_PER_ADDON] failures its other sources wait until no other
 * add-on, Telegram included, has a source left. Sources that failed in the last hours come after all of these.
 */
internal fun nextSourceFallbackCandidate(
    streams: List<StreamItem>,
    settings: PlayerSettingsUiState,
    triedKeys: Set<String>,
    failedAddonId: String?,
    failedInfoHash: String?,
    failuresByAddon: Map<String, Int> = emptyMap(),
    installedAddonNames: Set<String> = AddonRepository.uiState.value.addons.enabledAddons().map { it.displayTitle }.toSet() +
        UsenetPlayback.autoPlayAddonNames(),
    debridEnabled: Boolean = DebridSettingsRepository.snapshot().canResolvePlayableLinks,
    activeResolverProviderId: String? = DebridSettingsRepository.snapshot().activeResolverProviderId,
    isEpisode: Boolean = false,
): StreamItem? {
    val untried = streams.filterNot { stream ->
        val key = stream.playerSourceIdentityKey()
        (key != null && key in triedKeys) ||
            (failedInfoHash != null && stream.addonId == failedAddonId &&
                stream.p2pInfoHash.equals(failedInfoHash, ignoreCase = true))
    }
    // Shonti: cached debrid first, Telegram last. A source picked by hand (manual mode) falls back
    // in list order, the same way "first source" does.
    val smartSettings = SmartStreamSettingsRepository.state.value
    val manual = !smartSettings.autoPlay && settings.streamAutoPlayMode == StreamAutoPlayMode.MANUAL
    val (failedBefore, fresh) = untried.partition(FailedSources::contains)
    val (failing, others) = fresh.partition { (failuresByAddon[it.addonId] ?: 0) >= SOURCE_FALLBACK_FAILURES_PER_ADDON }
    for (tier in ShontiSourceTiers.split(others) + ShontiSourceTiers.split(failing) +
        ShontiSourceTiers.split(failedBefore)
    ) {
        if (tier.isEmpty()) continue
        val picked = if (smartSettings.autoPlay) {
            SmartStreamRanking.rankForAutoPlay(
                streams = tier,
                settings = smartSettings,
                device = currentSmartDeviceProfile(),
                debridEnabled = debridEnabled,
                isEpisode = isEpisode,
            ).ranked.firstOrNull()?.stream
        } else {
            StreamAutoPlaySelector.evaluateAutoPlayStream(
                streams = tier,
                mode = if (manual) StreamAutoPlayMode.FIRST_STREAM else settings.streamAutoPlayMode,
                regexPattern = settings.streamAutoPlayRegex,
                // Hand-picked sources were not limited by the auto-play scope, so their fallback is not.
                source = if (manual) StreamAutoPlaySource.ALL_SOURCES else settings.streamAutoPlaySource,
                installedAddonNames = installedAddonNames,
                selectedAddons = if (manual) emptySet() else settings.streamAutoPlaySelectedAddons,
                selectedPlugins = if (manual) emptySet() else settings.streamAutoPlaySelectedPlugins,
                debridEnabled = debridEnabled,
                activeResolverProviderId = activeResolverProviderId,
            ).readyStreams.firstOrNull()
        }
        if (picked != null) return picked
    }
    return null
}
