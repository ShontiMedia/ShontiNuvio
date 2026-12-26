package com.nuvio.app.features.player

import android.app.Application
import android.content.Context
import androidx.compose.ui.Modifier
import com.nuvio.app.features.streams.FailedSources
import com.nuvio.app.features.streams.SourceTraces
import com.nuvio.app.features.streams.StreamAutoPlayMode
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerSourceFallbackTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val failedUrl = "https://example.com/failed.mkv"
    private val candidates = (1..5).map { index ->
        StreamItem(name = "Source $index", url = "https://example.com/source-$index.mkv", addonName = "Test", addonId = "test")
    }

    @Before
    fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        listOf("nuvio_watch_progress", "nuvio_player_settings").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        PlayerSettingsStorage.initialize(context)
        WatchProgressStorage.initialize(context)
        WatchProgressRepository.clearLocalState()
    }

    @After
    fun cleanup() {
        scope.cancel()
        candidates.forEach { FailedSources.forget(SourceTraces.of(it)) }
        WatchProgressRepository.clearLocalState()
    }

    @Test
    fun nextCandidateIsTheFirstMatchNotTriedYet() {
        val tried = setOfNotNull(candidates[0].playerSourceIdentityKey())

        val next = nextSourceFallbackCandidate(candidates, settings(), tried)

        assertEquals(candidates[1], next)
    }

    @Test
    fun otherCopiesOfTheFailedTorrentAreSkipped() {
        val sameTorrent = StreamItem(name = "Same", url = "https://example.com/same.mkv", infoHash = HASH, addonName = "Test", addonId = "test")
        val other = candidates[0]

        val next = nextSourceFallbackCandidate(listOf(sameTorrent, other), settings(), emptySet(), failedInfoHash = HASH)

        assertEquals(other, next)
    }

    @Test
    fun noCandidateWhenEverySourceWasTried() {
        val tried = candidates.mapNotNull { it.playerSourceIdentityKey() }.toSet()

        assertNull(nextSourceFallbackCandidate(candidates, settings(), tried))
    }

    @Test
    fun regexModeOnlyFallsBackToMatchingSources() {
        val regexSettings = settings().copy(streamAutoPlayMode = StreamAutoPlayMode.REGEX_MATCH, streamAutoPlayRegex = "Source 3")

        assertEquals(candidates[2], nextSourceFallbackCandidate(candidates, regexSettings, emptySet()))
    }

    @Test
    fun replacementBeforePlaybackStartedKeepsTheResumePosition() {
        val runtime = runtime(initialPositionMs = 120_000L)

        runtime.playReplacementSource(candidates[0], candidates[0].url!!, "tt2026")

        assertEquals(candidates[0].url, runtime.activeSourceUrl)
        assertEquals(120_000L, runtime.activeInitialPositionMs)
        assertEquals(candidates[0].url, runtime.autoSelectedSourceUrl)
    }

    @Test
    fun noFallbackAfterTheConfiguredNumberOfSources() {
        val runtime = runtime()
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayFallbackMaxSources = 2)
        runtime.sourceFallbackAttempts = 2

        assertFalse(runtime.tryFallbackToNextSourceAfterError("failed"))
    }

    @Test
    fun sourcePickedByTheUserFallsBack() {
        assertTrue(runtime(autoSelected = false).tryFallbackToNextSourceAfterError("failed"))
    }

    @Test
    fun engineSwitchOnErrorGoesFirstThenTheFallback() {
        val runtime = runtime()
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(autoSwitchPlaybackEngineOnError = true)

        assertFalse(runtime.tryFallbackToNextSourceAfterError("failed"))
        // Once the other engine was tried for this source, the next source is.
        runtime.engineFailoverSourceIdentity = runtime.activePlaybackIdentity
        assertTrue(runtime.tryFallbackToNextSourceAfterError("failed"))
    }

    @Test
    fun failureAfterPlaybackStartedNeverFallsBack() {
        val runtime = runtime()
        runtime.initialLoadCompleted = true

        assertFalse(runtime.tryFallbackToNextSourceAfterError("failed"))
    }

    @Test
    fun manualSourceSelectionModeFallsBackToo() {
        // Shonti (owner 2026-12-12): a source that does not start moves on to the next one in manual mode too.
        val runtime = runtime()
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(streamAutoPlayMode = StreamAutoPlayMode.MANUAL)

        assertTrue(runtime.tryFallbackToNextSourceAfterError("failed"))
    }

    @Test
    fun theNextEpisodeAutoPlayPickedStartsTheFallbackOver() {
        val runtime = runtime()
        runtime.sourceFallbackAttempts = 2
        runtime.sourceFallbackTriedKeys += "earlier episode"
        val nextUrl = "https://example.com/next-episode.mkv"
        runtime.activeSourceUrl = nextUrl

        runtime.restartSourceFallback(nextUrl, PlayerSourceFallbackTried(keys = setOf("tried while resolving"), attempts = 1))

        assertEquals(nextUrl, runtime.autoSelectedSourceUrl)
        assertEquals(1, runtime.sourceFallbackAttempts)
        assertEquals(setOf("tried while resolving"), runtime.sourceFallbackTriedKeys)
    }

    @Test
    fun anEpisodeTheUserPickedHasNothingToFallBackFrom() {
        val runtime = runtime()
        val pickedUrl = "https://example.com/picked-episode.mkv"
        runtime.activeSourceUrl = pickedUrl

        runtime.restartSourceFallback(pickedUrl, autoSelection = null)

        assertNull(runtime.autoSelectedSourceUrl)
        assertEquals(0, runtime.sourceFallbackAttempts)
        assertFalse(runtime.tryFallbackToNextSourceAfterError("failed"))
    }

    @Test
    fun cachedDebridComesFirstAndTelegramLast() {
        val telegram = StreamItem(name = "Telegram", url = "http://127.0.0.1:8090/tg/1.mkv", addonName = "Telegram", addonId = "telegram")
        val free = StreamItem(name = "🔹 1080p • ", url = "https://example.com/free.mkv", addonName = "Test", addonId = "test")
        val uncached = StreamItem(name = "🔹 1080p • RD • ⏳ ממתין", url = "https://example.com/rd-wait.mkv", addonName = "Test", addonId = "test")
        val cached = StreamItem(name = "💎 4K • RD • 🏆 מאוחסן", url = "https://example.com/rd.mkv", addonName = "Test", addonId = "test")
        val list = listOf(telegram, free, uncached, cached)
        val manual = settings().copy(streamAutoPlayMode = StreamAutoPlayMode.MANUAL)

        assertEquals(cached, nextSourceFallbackCandidate(list, manual, emptySet()))
        assertEquals(free, nextSourceFallbackCandidate(list, manual, setOfNotNull(cached.playerSourceIdentityKey())))
        assertEquals(
            telegram,
            nextSourceFallbackCandidate(list, manual, listOf(cached, free, uncached).mapNotNull { it.playerSourceIdentityKey() }.toSet()),
        )
    }

    @Test
    fun torrentsWithoutDebridAreNotTriedInPlaceOfAFailedSource() {
        val torrent = StreamItem(name = "Torrent", infoHash = HASH, addonName = "Test", addonId = "addon:test")

        assertFalse(torrent.canReplaceFailedSource { false })
        assertTrue(torrent.canReplaceFailedSource { true })
        assertTrue(candidates[0].canReplaceFailedSource { false })
    }

    @Test
    fun theReplacementOfASourcePickedByTheUserFallsBackToo() {
        val runtime = runtime(autoSelected = false)

        runtime.playReplacementSource(candidates[0], candidates[0].url!!, "tt2026")

        assertTrue(runtime.tryFallbackToNextSourceAfterError("failed"))
    }

    @Test
    fun anAddonThatFailedTwiceWaitsBehindTheOthers() {
        val telegram = StreamItem(name = "Telegram", url = "https://example.com/tg.mkv", addonName = "Telegram", addonId = "tg")
        val manual = settings().copy(streamAutoPlayMode = StreamAutoPlayMode.MANUAL)
        val streams = candidates + telegram

        assertEquals(candidates[0], nextSourceFallbackCandidate(streams, manual, emptySet(), failuresByAddon = mapOf("test" to 1)))
        assertEquals(telegram, nextSourceFallbackCandidate(streams, manual, emptySet(), failuresByAddon = mapOf("test" to 2)))
        assertEquals(candidates[0], nextSourceFallbackCandidate(candidates, manual, emptySet(), failuresByAddon = mapOf("test" to 2)))
    }

    @Test
    fun aSourceThatFailedIsLeftForLastUntilItPlays() {
        val runtime = runtime()
        runtime.playReplacementSource(candidates[0], candidates[0].url!!, "tt2026")
        assertEquals(candidates[0], nextSourceFallbackCandidate(candidates, settings(), emptySet()))

        runtime.tryFallbackToNextSourceAfterError("failed")
        assertEquals(candidates[1], nextSourceFallbackCandidate(candidates, settings(), emptySet()))
        assertEquals(candidates[0], nextSourceFallbackCandidate(candidates.take(1), settings(), emptySet()))

        runtime.forgetFailedSource()
        assertEquals(candidates[0], nextSourceFallbackCandidate(candidates, settings(), emptySet()))
    }

    @Test
    fun aSlowSourceIsNotRememberedAsFailed() {
        val runtime = runtime(autoSelected = false)
        runtime.playReplacementSource(candidates[0], candidates[0].url!!, "tt2026")

        runtime.tryFallbackToNextSourceAfterError("slow", slowStart = true)
        assertEquals(candidates[0], nextSourceFallbackCandidate(candidates, settings(), emptySet()))
    }

    @Test
    fun aFailedSourceCountsForItsAddon() {
        val runtime = runtime()

        assertTrue(runtime.tryFallbackToNextSourceAfterError("failed"))

        assertEquals(1, runtime.sourceFallbackFailuresByAddon["test"])
    }

    @Test
    fun aSlowStartDoesNotWaitForTheEngineSwitch() {
        val runtime = runtime(autoSelected = false)
        runtime.playerSettingsUiState = runtime.playerSettingsUiState.copy(autoSwitchPlaybackEngineOnError = true)

        assertFalse(runtime.tryFallbackToNextSourceAfterError("failed"))
        assertTrue(runtime.tryFallbackToNextSourceAfterError("slow", slowStart = true))
    }

    @Test
    fun aSourceThatStartedIsNotReplacedForBeingSlow() {
        val runtime = runtime(autoSelected = false).apply { initialLoadCompleted = true }

        assertFalse(runtime.tryFallbackToNextSourceAfterError("slow", slowStart = true))
    }

    @Test
    fun onlyRemoteServersHaveAStartLimit() {
        assertTrue(hasHandPickedStartupLimit("https://example.com:8443/film.mkv"))
        assertTrue(hasHandPickedStartupLimit("http://user:pass@example.com/film.mkv"))
        assertFalse(hasHandPickedStartupLimit("http://127.0.0.1:37886/file/12"))
        assertFalse(hasHandPickedStartupLimit("http://localhost:8080/stream"))
        assertFalse(hasHandPickedStartupLimit("file:///storage/film.mkv"))
        assertFalse(hasHandPickedStartupLimit(""))
    }

    private fun settings() = PlayerSettingsUiState(
        streamAutoPlayMode = StreamAutoPlayMode.FIRST_STREAM,
        streamAutoPlayFallbackOnFailure = true,
        autoSwitchPlaybackEngineOnError = false,
        streamReuseLastLinkEnabled = false,
    )

    private fun nextSourceFallbackCandidate(
        streams: List<StreamItem>,
        settings: PlayerSettingsUiState,
        triedKeys: Set<String>,
        failedInfoHash: String? = null,
        failuresByAddon: Map<String, Int> = emptyMap(),
    ) = nextSourceFallbackCandidate(
        streams = streams,
        settings = settings,
        triedKeys = triedKeys,
        failedAddonId = "test",
        failedInfoHash = failedInfoHash,
        failuresByAddon = failuresByAddon,
        installedAddonNames = setOf("Test"),
        debridEnabled = false,
        activeResolverProviderId = null,
    )

    private fun runtime(autoSelected: Boolean = true, initialPositionMs: Long = 0L) = PlayerScreenRuntime(
        PlayerScreenArgs(
            profileId = 1,
            title = "Movie",
            sourceUrl = failedUrl,
            sourceAudioUrl = null,
            sourceHeaders = emptyMap(),
            sourceResponseHeaders = emptyMap(),
            streamType = null,
            providerName = "Test",
            streamTitle = "Failed",
            streamSubtitle = null,
            initialBingeGroup = null,
            pauseDescription = null,
            onBack = {},
            onOpenInExternalPlayer = null,
            onOpenExternalUrl = null,
            modifier = Modifier,
            logo = null,
            poster = null,
            background = null,
            seasonNumber = null,
            episodeNumber = null,
            episodeTitle = null,
            episodeThumbnail = null,
            contentType = "movie",
            videoId = "tt2026",
            parentMetaId = "tt2026",
            parentMetaType = "movie",
            providerAddonId = "test",
            torrentInfoHash = null,
            torrentFileIdx = null,
            torrentFilename = null,
            torrentTrackers = emptyList(),
            initialPositionMs = initialPositionMs,
            initialProgressFraction = null,
            stream = StreamItem(name = "Failed", url = failedUrl, addonName = "Test", addonId = "test"),
            sourceAutoSelected = autoSelected,
        ),
    ).apply {
        scope = this@PlayerSourceFallbackTest.scope
        playerSettingsUiState = settings()
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef01234567"
    }
}
