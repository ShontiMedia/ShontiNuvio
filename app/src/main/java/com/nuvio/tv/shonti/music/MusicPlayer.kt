package com.nuvio.tv.shonti.music

import android.util.Log
import com.nuvio.tv.data.trailer.InAppYouTubeExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import com.nuvio.tv.shonti.heEn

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
) {
    val current: MusicTrack? get() = queue.getOrNull(index)
    val hasNext: Boolean get() = index in 0 until queue.lastIndex
    val hasPrevious: Boolean get() = index > 0
}

/** What the lock screen / notification shows for the playing song. */
data class MusicNowPlaying(val title: String, val artist: String, val album: String?, val artworkUrl: String?, val durationMs: Long)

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
    private const val TAG = "MusicPlayer"
    private val youtube by lazy { InAppYouTubeExtractor() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val stateFlow = MutableStateFlow(MusicPlayerState())
    val state: StateFlow<MusicPlayerState> = stateFlow.asStateFlow()

    private var loadJob: Job? = null
    private var tickJob: Job? = null
    private var listenerSet = false
    private var skipsInARow = 0
    /** The song the skipping began at: the player goes back to it when the songs after it fail too. */
    private var firstFailed = -1
    /** Play was pressed on a song that failed: only that one is tried again. */
    private var retrying = false
    /** Several songs in a row failed: YouTube is blocking, and a retry that fails says so too. */
    private var blocked = false
    /** The engine holds the current song. While false (loading, or it failed) it still holds the one before. */
    private var engineHasCurrent = false
    private var originalOrder: List<MusicTrack> = emptyList()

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
        skipsInARow = 0
        retrying = false
        blocked = false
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
        stateFlow.value = s.copy(index = index)
        skipsInARow = 0
        retrying = false
        blocked = false
        startCurrent()
    }

    fun togglePlay() {
        val s = stateFlow.value
        when {
            s.current == null -> Unit
            s.isLoading -> Unit
            engineHasCurrent && MusicAudioEngine.isPlaying() -> MusicAudioEngine.pause()
            !engineHasCurrent -> {
                skipsInARow = 0
                retrying = true
                startCurrent()
            }
            else -> MusicAudioEngine.resume()
        }
        refreshNow()
    }

    fun next() {
        val s = stateFlow.value
        if (s.hasNext) jumpTo(s.index + 1) else if (s.queue.isNotEmpty()) {
            MusicAudioEngine.pause()
            MusicAudioEngine.seekTo(0)
            refreshNow()
        }
    }

    fun previous() {
        val s = stateFlow.value
        // like every player: past 3 seconds "previous" restarts the song
        if (MusicAudioEngine.positionMs() > 3_000 || !s.hasPrevious) {
            MusicAudioEngine.seekTo(0)
            refreshNow()
        } else {
            jumpTo(s.index - 1)
        }
    }

    fun seekTo(positionMs: Long) {
        MusicAudioEngine.seekTo(positionMs)
        refreshNow()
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

    fun stop() {
        loadJob?.cancel()
        tickJob?.cancel()
        engineHasCurrent = false
        MusicAudioEngine.stop()
        stateFlow.value = MusicPlayerState()
    }

    private fun startCurrent() {
        val track = stateFlow.value.current ?: return
        loadJob?.cancel()
        engineHasCurrent = false
        MusicAudioEngine.pause()
        stateFlow.value = stateFlow.value.copy(isLoading = true, isPlaying = false, positionMs = 0, durationMs = track.durationSec * 1000L, error = null, youtubeId = null)
        loadJob = scope.launch {
            val url = try {
                withTimeout(30_000) { resolveSound(track) }
            } catch (e: CancellationException) {
                if (!isActive) throw e
                null
            } catch (e: Throwable) {
                Log.w(TAG, "resolve ${track.title}: ${e.message}")
                null
            }
            if (url == null) {
                onError(heEn("אין מקור לשיר הזה", "No source for this song"))
                return@launch
            }
            MusicAudioEngine.play(
                url,
                MusicNowPlaying(track.title, track.artist, track.album, track.artworkUrl, track.durationSec * 1000L),
            )
            engineHasCurrent = true
            MusicLibrary.notePlayed(track)
            skipsInARow = 0
            retrying = false
            blocked = false
            stateFlow.value = stateFlow.value.copy(isLoading = false)
            startTicker()
        }
    }

    private suspend fun resolveSound(track: MusicTrack): String? {
        val answer = EclipseMusicClient.stream(track)
        val youtubeId = answer.youtubeId ?: return answer.url
        stateFlow.value = stateFlow.value.copy(youtubeId = youtubeId)
        return youtube.extractAudioUrl("https://www.youtube.com/watch?v=$youtubeId")
    }

    /** The song's clip (video + its sound) for the 🎬 screen, up to 1080p. */
    suspend fun clipSource(): com.nuvio.tv.data.trailer.TrailerPlaybackSource? {
        val id = stateFlow.value.youtubeId ?: return null
        return youtube.extractPlaybackSource("https://www.youtube.com/watch?v=$id", maxVideoHeight = 1080)
    }

    /** The clip screen took over: the sound waits, then carries on from where the video stopped. */
    fun pauseForClip(): Long {
        val at = MusicAudioEngine.positionMs()
        MusicAudioEngine.pause()
        return at
    }

    fun resumeAfterClip(positionMs: Long) {
        if (stateFlow.value.current == null || !engineHasCurrent) return
        MusicAudioEngine.seekTo(positionMs)
        MusicAudioEngine.resume()
    }

    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (isActive) {
                refreshNow()
                delay(500)
            }
        }
    }

    private fun refreshNow() {
        val s = stateFlow.value
        if (s.current == null) return
        val duration = MusicAudioEngine.durationMs().takeIf { it > 0 && engineHasCurrent } ?: s.durationMs
        stateFlow.value = s.copy(
            isPlaying = MusicAudioEngine.isPlaying(),
            positionMs = if (!engineHasCurrent) 0 else MusicAudioEngine.positionMs(),
            durationMs = duration,
        )
    }

    // ---- engine callbacks (main thread) ----

    override fun onEnded() {
        val s = stateFlow.value
        when {
            s.repeatOne -> {
                MusicAudioEngine.seekTo(0)
                MusicAudioEngine.resume()
            }
            s.hasNext -> jumpTo(s.index + 1)
            else -> refreshNow()
        }
    }

    override fun onError(message: String) {
        val s = stateFlow.value
        Log.w(TAG, "playback error: $message")
        engineHasCurrent = false
        stateFlow.value = s.copy(isLoading = false, isPlaying = false, error = message)
        // a song with no source is skipped, but at most 2 in a row: when YouTube blocks for a while
        // ("confirm you're not a bot") every song fails, so go back to the first one and stop there
        // instead of racing through the queue
        if (retrying) {
            if (blocked) stateFlow.value = stateFlow.value.copy(error = blockedMessage())
            return
        }
        if (s.hasNext && skipsInARow < 2) {
            if (skipsInARow == 0) firstFailed = s.index
            skipsInARow++
            stateFlow.value = stateFlow.value.copy(index = s.index + 1)
            startCurrent()
        } else if (skipsInARow >= 2) {
            blocked = true
            val back = firstFailed.takeIf { it in s.queue.indices } ?: s.index
            stateFlow.value = stateFlow.value.copy(
                index = back,
                positionMs = 0,
                durationMs = s.queue[back].durationSec * 1000L,
                youtubeId = null,
                error = blockedMessage()
            )
        }
    }

    private fun blockedMessage() = heEn("יוטיוב חוסם כרגע. נסו שוב בעוד כמה דקות", "YouTube is blocking for now. Try again in a few minutes")

    override fun onRemoteNext() = next()
    override fun onRemotePrevious() = previous()
    override fun onRemotePlayPause() = togglePlay()
}
