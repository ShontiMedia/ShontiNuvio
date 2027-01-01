package com.nuvio.app.features.music

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.features.trailer.TrailerPlaybackResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import com.nuvio.app.shonti.heEn
import kotlin.time.TimeSource

/** What the music screen shows about playback. */
data class MusicPlayerState(
    val queue: List<MusicTrack> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatOne: Boolean = false,
    val error: String? = null,
    /** The YouTube video the song's sound comes from: its clip can be shown (🎬). */
    val youtubeId: String? = null,
    /** The sound comes from the viewer's debrid cloud. */
    val fromDebrid: Boolean = false,
) {
    val current: MusicTrack? get() = queue.getOrNull(index)
    val hasNext: Boolean get() = index in 0 until queue.lastIndex
    val hasPrevious: Boolean get() = index > 0

    /** A podcast episode, not a song: no radio, lyrics, clip or likes. */
    val isPodcast: Boolean get() = current?.isPodcast == true
}

/** What the lock screen / notification shows for the playing song. */
data class MusicNowPlaying(val title: String, val artist: String, val album: String?, val artworkUrl: String?, val durationMs: Long)

/**
 * The platform sound player: Android = media3 ExoPlayer in a media session service (notification + lock
 * screen, keeps playing in the background); iPhone = AVPlayer with the playback audio session and the
 * Now Playing / remote commands. It plays one URL at a time; the queue lives in [MusicPlayer].
 */
expect object MusicAudioEngine {
    /** Plays [url] from [startMs]; [paused]: made ready there, but not started. */
    fun play(url: String, info: MusicNowPlaying, startMs: Long, paused: Boolean)

    /**
     * Starts loading [url], the song after this one; [play] with the same link then starts it at once. The engine
     * never moves on to it by itself. False: too late for this song.
     */
    fun prepareNext(url: String, info: MusicNowPlaying): Boolean
    fun clearNext()

    /** The rest of the song is loaded: nothing more is needed from the network. */
    fun isLoadedToEnd(): Boolean
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun stop()
    fun isPlaying(): Boolean

    /** Playing, or would be if it had sound to play (loading, or it just failed). */
    fun wantsToPlay(): Boolean

    /** The song ran out of loaded sound because the device is offline, and carries on by itself after that. */
    fun waitsForNetwork(): Boolean
    fun positionMs(): Long
    fun durationMs(): Long

    /** 1: as recorded. Stays for what plays after this, until it is set again. */
    fun setSpeed(speed: Float)

    /** Set once by [MusicPlayer]: song ended, failed, or a lock-screen / headset button was pressed. */
    fun setListener(listener: MusicEngineListener)
}

interface MusicEngineListener {
    fun onEnded()
    fun onError(message: String)
    fun onRemoteNext()
    fun onRemotePrevious()
    fun onRemotePlayPause()
}

/**
 * The music queue: resolves each song's sound when it starts (the add-on's `stream/{id}`, and for a YouTube
 * answer the audio pulled on the device), skips a song that has no source, and moves on when one ends.
 */
object MusicPlayer : MusicEngineListener {
    private val log = Logger.withTag("MusicPlayer")
    /** Of the 30 seconds a look-up has, the most the debrid cloud may take. */
    private const val DEBRID_WAIT_MS = 10_000L
    private const val REFUSED_WAIT_MS = 5_000L
    private const val RADIO_WAIT_MS = 15_000L
    private const val RADIO_RETRY_MS = 30_000L
    private const val NOTE_EVERY_MS = 15_000L
    /** Podcasts: how far the two skip buttons (also a headset's next / previous) go. */
    const val SKIP_BACK_MS = 15_000L
    const val SKIP_ON_MS = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val stateFlow = MutableStateFlow(MusicPlayerState())
    val state: StateFlow<MusicPlayerState> = stateFlow.asStateFlow()

    private var loadJob: Job? = null
    private var tickJob: Job? = null
    private var listenerSet = false
    private var skipsInARow = 0
    /** Waits for a refusing YouTube since something last played. */
    private var refusedWaits = 0
    /** The engine holds the current song. While false (loading, or it failed) it still holds the one before. */
    private var engineHasCurrent = false
    private val recovery = MusicRecovery()
    /** Where the current song starts once its link is there: 0, or where it broke off. */
    private var startAtMs = 0L
    /** The engine may still say 0 for a moment after starting further in: until it gets there, [startAtMs] counts. */
    private var gettingToStart = false
    /** It broke off while paused (or a clip took over meanwhile): it is made ready, but stays paused. */
    private var startPaused = false
    /** The link playing now: the one to avoid when it stops being accepted. */
    private var currentUrl: String? = null
    /** The current song is waiting for the network to come back. */
    private var waitingForNetwork = false
    private val clock = TimeSource.Monotonic.markNow()
    private var originalOrder: List<MusicTrack> = emptyList()
    private val nextUp = MusicNextUp()
    private var nextJob: Job? = null
    /** The song [nextJob] looks up. */
    private var nextJobSong: String? = null
    /** The engine is loading the next song too. */
    private var engineHasNext = false
    private var radioJob: Job? = null
    /** The place in the queue [radioJob] looks for songs after. */
    private var radioFor: String? = null
    /** The place in the queue that similar songs were asked for already, found or not. */
    private var radioAsked: String? = null
    private var radioNotBefore = 0L
    /** The queue has ended (or "next" was pressed on its last song): play the first song the radio brings. */
    private var radioThenNext = false
    /** Links that came from the viewer's debrid cloud. */
    private val debridUrls = mutableSetOf<String>()
    /** The episode's place as it was last written down, and when. */
    private var notedMs = -1L
    private var notedAt = 0L
    /** The episode was heard to its end: where the player stands says nothing any more. */
    private var episodeDone = false

    private fun ensureListener() {
        if (!listenerSet) {
            MusicAudioEngine.setListener(this)
            listenerSet = true
        }
    }

    /** Plays [tracks] from [startIndex] (a whole album, chart or search list becomes the queue). */
    fun playQueue(tracks: List<MusicTrack>, startIndex: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        ensureListener()
        forgetRadio()
        noteEpisode()
        originalOrder = tracks
        val queue: List<MusicTrack>
        val index: Int
        if (shuffle) {
            val first = tracks[startIndex.coerceIn(0, tracks.lastIndex)]
            queue = listOf(first) + (tracks - first).shuffled()
            index = 0
        } else {
            queue = tracks
            index = startIndex.coerceIn(0, tracks.lastIndex)
        }
        stateFlow.value = stateFlow.value.copy(queue = queue, index = index, shuffle = shuffle, error = null)
        if (stateFlow.value.isPodcast) stateFlow.value = stateFlow.value.copy(repeatOne = false)
        skipsInARow = 0
        refusedWaits = 0
        startCurrent()
    }

    /** Adds a song right after the playing one. */
    fun playNext(track: MusicTrack) {
        val s = stateFlow.value
        if (s.current == null) return playQueue(listOf(track))
        val queue = s.queue.toMutableList().apply { add(s.index + 1, track) }
        stateFlow.value = s.copy(queue = queue)
    }

    fun addToQueue(track: MusicTrack) {
        val s = stateFlow.value
        if (s.current == null) return playQueue(listOf(track))
        stateFlow.value = s.copy(queue = s.queue + track)
    }

    fun jumpTo(index: Int) {
        val s = stateFlow.value
        if (index !in s.queue.indices) return
        noteEpisode()
        stateFlow.value = s.copy(index = index)
        skipsInARow = 0
        refusedWaits = 0
        startCurrent()
    }

    fun togglePlay() {
        val s = stateFlow.value
        episodeDone = false
        when {
            s.current == null -> Unit
            // Offline: ask again now instead of at the next check.
            waitingForNetwork -> startCurrent(startAtMs)
            s.isLoading -> Unit
            MusicAudioEngine.isPlaying() -> MusicAudioEngine.pause()
            !engineHasCurrent -> startCurrent(startAtMs)
            else -> MusicAudioEngine.resume()
        }
        refreshNow()
    }

    fun next() {
        val s = stateFlow.value
        if (s.hasNext) jumpTo(s.index + 1) else if (s.queue.isNotEmpty() && !s.isPodcast) {
            MusicAudioEngine.pause()
            MusicAudioEngine.seekTo(0)
            goOnWithRadio()
            refreshNow()
        }
    }

    fun previous() {
        val s = stateFlow.value
        if (s.isPodcast) {
            // Starting an hour-long episode over by a slip of the finger would lose the place in it.
            if (s.hasPrevious) jumpTo(s.index - 1)
            return
        }
        // like every player: past 3 seconds "previous" restarts the song
        if (MusicAudioEngine.positionMs() > 3_000 || !s.hasPrevious) {
            seekTo(0)
        } else {
            jumpTo(s.index - 1)
        }
    }

    fun seekTo(positionMs: Long) {
        episodeDone = false
        gettingToStart = false
        if (!engineHasCurrent) startAtMs = positionMs.coerceAtLeast(0)
        MusicAudioEngine.seekTo(positionMs)
        refreshNow()
    }

    /** [byMs] on, or back when it is negative. */
    fun skip(byMs: Long) {
        val s = stateFlow.value
        if (s.current == null) return
        val from = position()
        val to = (from + byMs).coerceAtLeast(0)
        // Not past the end: that would mark it as heard.
        seekTo(if (s.durationMs > 0) to.coerceAtMost((s.durationMs - 1_000).coerceAtLeast(0)) else to)
    }

    fun setPodcastSpeed(speed: Float) {
        PodcastLibrary.setSpeed(speed)
        if (engineHasCurrent && stateFlow.value.isPodcast) MusicAudioEngine.setSpeed(speed)
    }

    /** Writes down where the episode is. The queue must still be at it. */
    private fun noteEpisode() {
        val s = stateFlow.value
        val episode = s.current?.takeIf { it.isPodcast } ?: return
        if (!engineHasCurrent || episodeDone) return
        notedMs = position()
        notedAt = now()
        PodcastLibrary.noteProgress(episode, notedMs, MusicAudioEngine.durationMs())
    }

    /** Every few seconds while it plays, and once it is paused or moved. */
    private fun noteEpisodeInTime() {
        if (!stateFlow.value.isPodcast || !engineHasCurrent || episodeDone) return
        val moved = position() != notedMs
        if (moved && (now() - notedAt >= NOTE_EVERY_MS || !MusicAudioEngine.wantsToPlay())) noteEpisode()
    }

    fun toggleShuffle() {
        val s = stateFlow.value
        val current = s.current ?: return
        if (s.shuffle) {
            val idx = originalOrder.indexOfFirst { it.sameAs(current) }.coerceAtLeast(0)
            stateFlow.value = s.copy(queue = originalOrder.ifEmpty { s.queue }, index = idx, shuffle = false)
        } else {
            val rest = (s.queue - current).shuffled()
            stateFlow.value = s.copy(queue = listOf(current) + rest, index = 0, shuffle = true)
        }
    }

    fun toggleRepeatOne() {
        stateFlow.value = stateFlow.value.copy(repeatOne = !stateFlow.value.repeatOne)
    }

    /** The song's clip (video + its sound) for the 🎬 view. */
    suspend fun clipSource(): com.nuvio.app.features.trailer.TrailerPlaybackSource? {
        val id = stateFlow.value.youtubeId ?: return null
        return TrailerPlaybackResolver.resolveFromYouTubeUrl("https://www.youtube.com/watch?v=$id")
    }

    /** The clip took over: the sound waits, then carries on from where the video stopped. */
    fun pauseForClip(): Long {
        val at = position()
        if (!engineHasCurrent) startPaused = true
        MusicAudioEngine.pause()
        return at
    }

    fun resumeAfterClip(positionMs: Long) {
        if (stateFlow.value.current == null) return
        startPaused = false
        if (!engineHasCurrent) {
            // Still getting its (new) link: it starts from here once it has it.
            if (positionMs > 0) startAtMs = positionMs
            return
        }
        if (positionMs > 0) {
            gettingToStart = false
            MusicAudioEngine.seekTo(positionMs)
        }
        MusicAudioEngine.resume()
    }

    fun stop() {
        noteEpisode()
        loadJob?.cancel()
        forgetNext()
        forgetRadio()
        tickJob?.cancel()
        engineHasCurrent = false
        startAtMs = 0
        currentUrl = null
        waitingForNetwork = false
        debridUrls.clear()
        MusicAudioEngine.stop()
        stateFlow.value = MusicPlayerState()
    }

    private fun startCurrent(from: Long? = null) {
        val track = stateFlow.value.current ?: return
        // An episode carries on from where it was stopped last time.
        val fromMs = from ?: if (track.isPodcast) PodcastLibrary.startMs(track) else 0
        notedMs = -1
        notedAt = now()
        episodeDone = false
        loadJob?.cancel()
        // Being looked up already (it was the next song): wait for that answer instead of asking twice.
        val underWay = nextJob?.takeIf { it.isActive && nextJobSong == track.key() }
        if (underWay == null) nextJob?.cancel()
        waitingForNetwork = false
        engineHasCurrent = false
        startAtMs = fromMs
        startPaused = false
        currentUrl = null
        recovery.newSong(songKey())
        MusicAudioEngine.pause()
        stateFlow.value = stateFlow.value.copy(isLoading = true, isPlaying = false, positionMs = fromMs, durationMs = track.durationSec * 1000L, error = null, youtubeId = null, fromDebrid = false)
        loadJob = scope.launch {
            underWay?.join()
            val ready = nextUp.take(track.key(), now())
            if (ready != null) {
                stateFlow.value = stateFlow.value.copy(youtubeId = ready.youtubeId)
                playFrom(track, ready.url)
                if (!track.isPodcast) MusicLibrary.notePlayed(track)
                return@launch
            }
            val link = findMusicLink(
                songBroke = false,
                isOnline = ::isOnline,
                mayTryAgain = ::waitForYouTube,
                delayMs = { REFUSED_WAIT_MS * refusedWaits },
                onWaiting = ::showWaiting,
            ) { lookUp(track, refusedUrl = null, onVideo = ::showVideo) }
            when (link) {
                is MusicLink.Found -> {
                    playFrom(track, link.url)
                    if (!track.isPodcast) MusicLibrary.notePlayed(track)
                }
                MusicLink.None -> failed(if (track.isPodcast) episodeMessage() else heEn("אין מקור לשיר הזה", "No source for this song"))
                MusicLink.Offline -> stayOffline()
            }
        }
    }

    /** The song broke off at [atMs]: a new link for it, and on from there. */
    private fun recoverCurrent(atMs: Long, paused: Boolean) {
        val track = stateFlow.value.current ?: return
        val refused = currentUrl
        loadJob?.cancel()
        waitingForNetwork = false
        engineHasCurrent = false
        startAtMs = atMs
        startPaused = paused
        stateFlow.value = stateFlow.value.copy(isLoading = true, isPlaying = false, positionMs = atMs, error = null)
        loadJob = scope.launch {
            val link = findMusicLink(
                songBroke = true,
                isOnline = ::isOnline,
                mayTryAgain = { recovery.shouldRetry(songKey(), now()) },
                delayMs = recovery::delayMs,
                onWaiting = ::showWaiting,
            ) { lookUp(track, refused, onVideo = ::showVideo) }
            when (link) {
                is MusicLink.Found -> playFrom(track, link.url)
                MusicLink.None -> failed(if (track.isPodcast) episodeMessage() else heEn("השיר נקטע ולא נמצא לו קישור חדש", "The song broke off and no new link was found"))
                MusicLink.Offline -> stayOffline()
            }
        }
    }

    /** YouTube refused for now, and the song may wait for it once more instead of being skipped. */
    private fun waitForYouTube(): Boolean {
        if (stateFlow.value.isPodcast) return false
        if (!TrailerPlaybackResolver.songWasRefused() || refusedWaits >= 2) return false
        refusedWaits++
        stateFlow.value = stateFlow.value.copy(error = heEn("יוטיוב לא עונה כרגע. מנסים שוב בעוד רגע", "YouTube isn't answering right now. Trying again in a moment"))
        return true
    }

    private suspend fun isOnline(): Boolean = NetworkStatusRepository.isInternetReachable()

    private fun showWaiting(waiting: Boolean) {
        waitingForNetwork = waiting
        stateFlow.value = stateFlow.value.copy(error = if (waiting) offlineMessage() else null)
    }

    /** The network stayed away for long: the same song and second stay, and nothing starts by itself any more. */
    private fun stayOffline() {
        waitingForNetwork = false
        stateFlow.value = stateFlow.value.copy(isLoading = false, isPlaying = false, error = heEn("אין חיבור לאינטרנט", "No internet connection"))
    }

    private fun episodeMessage() = heEn("לא הצלחנו לנגן את הפרק הזה. נסו שוב עוד מעט", "Could not play this episode. Try again in a while")

    private fun offlineMessage() = if (stateFlow.value.isPodcast) {
        heEn("אין חיבור לאינטרנט. הפרק ימשיך כשהחיבור יחזור", "No internet connection. The episode carries on when it is back")
    } else heEn("אין חיבור לאינטרנט. השיר ימשיך כשהחיבור יחזור", "No internet connection. The song carries on when it is back")

    private fun playFrom(track: MusicTrack, url: String) {
        currentUrl = url
        MusicAudioEngine.play(
            url,
            track.nowPlaying(),
            startAtMs,
            startPaused,
        )
        MusicAudioEngine.setSpeed(if (track.isPodcast) PodcastLibrary.speed.value else 1f)
        startPaused = false
        engineHasCurrent = true
        engineHasNext = false
        gettingToStart = startAtMs > 0
        skipsInARow = 0
        refusedWaits = 0
        val fromDebrid = url in debridUrls
        stateFlow.value = stateFlow.value.copy(isLoading = false, error = null, fromDebrid = fromDebrid)
        startTicker()
        if (fromDebrid && stateFlow.value.youtubeId == null) findVideo(track)
    }

    /** Looks the next song up while this one plays, and lets the engine load it. */
    private fun prepareNext() {
        val s = stateFlow.value
        val next = s.queue.getOrNull(s.index + 1)
        if (next == null || s.repeatOne) {
            if (engineHasNext || nextJob?.isActive == true) forgetNext()
            return
        }
        if (!engineHasCurrent) return
        val song = next.key()
        val ready = nextUp.readyFor(song, now())
        if (ready != null) {
            if (!engineHasNext) engineHasNext = MusicAudioEngine.prepareNext(ready.url, next.nowPlaying())
            return
        }
        // The queue changed: what was made ready isn't next any more.
        if (engineHasNext) forgetNext()
        if (!MusicAudioEngine.isPlaying()) return
        val at = MusicAudioEngine.positionMs()
        if (!nextUp.shouldAsk(song, at, MusicAudioEngine.durationMs(), MusicAudioEngine.isLoadedToEnd(), now())) return
        nextUp.asking(song)
        nextJob?.cancel()
        nextJobSong = song
        nextJob = scope.launch {
            if (!isOnline()) {
                nextUp.offline(song, now())
                return@launch
            }
            var video: String? = null
            val url = lookUp(next, refusedUrl = null, onVideo = { video = it })
            if (url != null) nextUp.found(song, url, video, now()) else if (TrailerPlaybackResolver.songWasRefused()) nextUp.refused(song, now())
        }
    }

    /**
     * "More like this": [track] keeps playing (or starts), and similar songs replace what was to come after it.
     * [onDone] says whether there were any.
     */
    fun startRadio(track: MusicTrack, onDone: (Boolean) -> Unit) {
        if (stateFlow.value.current?.key() != track.key()) playQueue(listOf(track))
        askRadio(seeds = listOf(track), replace = true, onDone = onDone)
    }

    /** The last song is playing: similar ones join the queue in good time, so that the next one can be made ready too. */
    private fun extendWithRadio() {
        val s = stateFlow.value
        if (s.isPodcast || s.hasNext || s.repeatOne || !MusicRadio.auto.value || !engineHasCurrent) return
        if (radioJob?.isActive == true || radioAsked == songKey() || now() < radioNotBefore) return
        if (!MusicAudioEngine.isPlaying() || MusicAudioEngine.positionMs() < MusicNextUp.SETTLED_MS) return
        askRadio(seeds = s.queue.asReversed(), replace = false)
    }

    /** Nothing is left to play: wait for the radio's first song, if there may be one. */
    private fun goOnWithRadio() {
        val s = stateFlow.value
        if (s.isPodcast || !MusicRadio.auto.value || s.repeatOne) return
        val place = songKey()
        if (radioJob?.isActive != true || radioFor != place) {
            if (radioAsked == place) return
            askRadio(seeds = s.queue.asReversed(), replace = false)
        }
        radioThenNext = true
        stateFlow.value = stateFlow.value.copy(isLoading = true)
    }

    private fun askRadio(seeds: List<MusicTrack>, replace: Boolean, onDone: (Boolean) -> Unit = {}) {
        forgetRadio()
        val place = songKey()
        radioFor = place
        radioJob = scope.launch {
            val heard = stateFlow.value.run { if (replace) queue.take(index + 1) else queue }
            val songs = try {
                withTimeout(RADIO_WAIT_MS) { MusicRadio.songsLike(seeds, heard) }
            } catch (e: Throwable) {
                // Only a timeout is a failure; another queue having been picked stops here.
                currentCoroutineContext().ensureActive()
                log.w { "radio: ${e.message}" }
                null
            }
            val goOn = radioThenNext
            radioThenNext = false
            if (songs == null) radioNotBefore = now() + RADIO_RETRY_MS else radioAsked = place
            // Another song was picked meanwhile: these are not for it.
            if (songKey() != place) return@launch onDone(false)
            val s = stateFlow.value
            if (!songs.isNullOrEmpty() && (replace || !s.hasNext)) {
                val queue = (if (replace) s.queue.take(s.index + 1) else s.queue) + songs
                originalOrder = if (replace) queue else originalOrder + songs
                stateFlow.value = s.copy(queue = queue, shuffle = s.shuffle && !replace)
            }
            if (goOn) {
                stateFlow.value = stateFlow.value.copy(isLoading = false)
                if (stateFlow.value.hasNext) jumpTo(stateFlow.value.index + 1)
            }
            onDone(!songs.isNullOrEmpty())
        }
    }

    private fun forgetRadio() {
        radioJob?.cancel()
        radioFor = null
        radioAsked = null
        radioNotBefore = 0
        radioThenNext = false
    }

    private fun forgetNext() {
        nextJob?.cancel()
        nextUp.clear()
        engineHasNext = false
        MusicAudioEngine.clearNext()
    }

    private fun MusicTrack.key(): String = "$addonBase/$id"

    private fun MusicTrack.nowPlaying() = MusicNowPlaying(title, artist, album, artworkUrl, durationSec * 1000L)

    private fun showVideo(youtubeId: String) {
        stateFlow.value = stateFlow.value.copy(youtubeId = youtubeId)
    }

    private suspend fun lookUp(track: MusicTrack, refusedUrl: String?, onVideo: (String) -> Unit): String? = try {
        withTimeout(30_000) { resolveSound(track, refusedUrl, onVideo) }
    } catch (e: CancellationException) {
        // Only a timeout is "no link"; another song having been picked stops here.
        currentCoroutineContext().ensureActive()
        null
    } catch (e: Throwable) {
        log.w { "resolve ${track.title}: ${e.message}" }
        null
    }

    private suspend fun resolveSound(track: MusicTrack, refusedUrl: String?, onVideo: (String) -> Unit): String? {
        if (track.isPodcast) return episodeSound(track, refusedUrl)
        // Our own add-on always answers with YouTube: no need to wait for it before looking in the debrid cloud.
        val ours = track.addonBase == MusicLibrary.SHONTI_MUSIC_URL
        if (ours) debridSound(track, refusedUrl)?.let { return it }
        val answer = EclipseMusicClient.stream(track)
        val youtubeId = answer.youtubeId ?: return answer.url.also { if (track.addonBase == DebridCloudMusic.BASE) debridUrls += it }
        if (!ours) debridSound(track, refusedUrl)?.let {
            onVideo(youtubeId)
            return it
        }
        onVideo(youtubeId)
        return TrailerPlaybackResolver.resolveAudioUrlFromYouTubeUrl("https://www.youtube.com/watch?v=$youtubeId", refusedUrl)
    }

    /** An episode's sound is a plain file. One that stopped working may have moved: its feed knows. */
    private suspend fun episodeSound(track: MusicTrack, refusedUrl: String?): String? {
        if (refusedUrl == null) return track.streamUrl
        val show = PodcastLibrary.shows.value.firstOrNull { it.id == track.albumId } ?: track.albumId?.let { PodcastDirectory.show(it) }
        return show?.let { PodcastDirectory.episodes(it, fresh = true) }?.firstOrNull { it.track.sameAs(track) }?.track?.streamUrl ?: track.streamUrl
    }

    /** The song from the viewer's debrid cloud. Null (not there, too slow, just failed): YouTube has it. */
    private suspend fun debridSound(track: MusicTrack, refusedUrl: String?): String? {
        // The link that broke off may have been the debrid one: carry on with YouTube's.
        if (refusedUrl != null) return null
        return try {
            withTimeoutOrNull(DEBRID_WAIT_MS) { DebridCloudMusic.findSong(track)?.let { DebridCloudMusic.streamUrl(it) } }
                ?.also { debridUrls += it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.w { "debrid ${track.title}: ${e.message}" }
            null
        }
    }

    /** A debrid song has its clip (🎬) too: which video it is, asked for while the song already plays. */
    private fun findVideo(track: MusicTrack) {
        if (track.addonBase == DebridCloudMusic.BASE) return
        scope.launch {
            val id = runCatching { EclipseMusicClient.stream(track).youtubeId }.getOrNull() ?: return@launch
            if (stateFlow.value.current?.key() == track.key()) showVideo(id)
        }
    }

    /** The song in its place in the queue: the same song listed twice is two. */
    private fun songKey(): String = stateFlow.value.let { "${it.index}/${it.current?.addonBase}/${it.current?.id}" }

    private fun now(): Long = clock.elapsedNow().inWholeMilliseconds

    /** Where the current song is, also while it is getting its link or making its way to [startAtMs]. */
    private fun position(): Long {
        if (!engineHasCurrent) return startAtMs
        val at = MusicAudioEngine.positionMs()
        // Asking an iPhone for its position can find that the song failed, and start its recovery.
        if (!engineHasCurrent) return startAtMs
        if (gettingToStart && at < startAtMs - 1_000) return startAtMs
        gettingToStart = false
        return at
    }

    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (isActive) {
                refreshNow()
                noteEpisodeInTime()
                prepareNext()
                extendWithRadio()
                delay(500)
            }
        }
    }

    private fun refreshNow() {
        // First: on an iPhone this can find that the song failed, which changes the state.
        val at = position()
        val s = stateFlow.value
        if (s.current == null) return
        val duration = MusicAudioEngine.durationMs().takeIf { it > 0 && engineHasCurrent } ?: s.durationMs
        // The engine waits out a short time offline by itself, with the song it already has.
        val engineWaits = engineHasCurrent && MusicAudioEngine.waitsForNetwork()
        stateFlow.value = s.copy(
            error = if (engineWaits) offlineMessage() else if (engineHasCurrent) null else s.error,
            isPlaying = MusicAudioEngine.isPlaying(),
            positionMs = at,
            durationMs = duration,
        )
    }

    // ---- engine callbacks (main thread) ----

    override fun onEnded() {
        // The song before, while this one is still loading.
        if (!engineHasCurrent) return
        val s = stateFlow.value
        val at = position()
        // A feed's length is often wrong: the host puts advertisements into the file.
        val listedMs = if (s.isPodcast) 0 else (s.current?.durationSec ?: 0) * 1000L
        if (recovery.endedEarly(songKey(), at, MusicAudioEngine.durationMs(), listedMs)) {
            log.w { "ended early at ${at / 1000} s, getting a new link" }
            recoverCurrent(at, paused = false)
            return
        }
        s.current?.takeIf { it.isPodcast }?.let {
            PodcastLibrary.noteDone(it, MusicAudioEngine.durationMs())
            episodeDone = true
        }
        when {
            s.repeatOne -> {
                MusicAudioEngine.seekTo(0)
                MusicAudioEngine.resume()
            }
            s.hasNext -> jumpTo(s.index + 1)
            else -> {
                // Play must not go on to a song that has left the queue.
                forgetNext()
                if (s.isPodcast) {
                    MusicAudioEngine.pause()
                    MusicAudioEngine.seekTo(0)
                }
                goOnWithRadio()
                refreshNow()
            }
        }
    }

    override fun onError(message: String) {
        val s = stateFlow.value
        log.w { "playback error: $message" }
        // The song before, while this one is still loading.
        if (!engineHasCurrent || s.current == null) return
        startPaused = !MusicAudioEngine.wantsToPlay()
        startAtMs = position()
        // It was playing (or paused) and its link gave out: carry on from the same second with a new one.
        recoverCurrent(startAtMs, startPaused)
    }

    /** The current song can't be played: on to the next one. */
    private fun failed(message: String) {
        val s = stateFlow.value
        engineHasCurrent = false
        stateFlow.value = s.copy(isLoading = false, isPlaying = false, error = message)
        // Paused, or its clip is on screen: nothing else starts playing by itself.
        if (startPaused || s.isPodcast) return
        // a song with no source is skipped, but at most 2 in a row: when YouTube blocks for a while
        // ("confirm you're not a bot") every song fails, so stop instead of racing through the queue
        if (s.hasNext && skipsInARow < 2) {
            skipsInARow++
            stateFlow.value = stateFlow.value.copy(index = s.index + 1)
            startCurrent()
        } else if (skipsInARow >= 2) {
            stateFlow.value = stateFlow.value.copy(
                error = heEn("יוטיוב חוסם כרגע. נסו שוב בעוד כמה דקות", "YouTube is blocking for now. Try again in a few minutes")
            )
        }
    }

    override fun onRemoteNext() = if (stateFlow.value.isPodcast) skip(SKIP_ON_MS) else next()
    override fun onRemotePrevious() = if (stateFlow.value.isPodcast) skip(-SKIP_BACK_MS) else previous()
    override fun onRemotePlayPause() = togglePlay()
}
