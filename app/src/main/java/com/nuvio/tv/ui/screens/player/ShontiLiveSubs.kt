package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.player.audiosync.AudioSyncDecoder
import com.nuvio.tv.ui.screens.player.audiosync.PlaybackPcmListener
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shonti live TV AI subtitles ("תרגם לייב TV", owner 2026-12-04): while a Live TV channel plays, the player's own
 * decoded audio (the PlaybackAudioTap that AutoSync already installs) is cut into 4-8 second chunks at speech pauses,
 * sent to shonti-nuvio.dev/api/public/hebsubs/live, and the Hebrew lines that come back are shown over the picture.
 * Foreign speech is translated, Hebrew speech is written down (the transcription pilot).
 *
 * Only for a viewer who linked their own Gemini key and turned the toggle on: the site runs it on that key alone,
 * never on Shonti's keys, and there is no Whisper / Groq fallback (owner rule). The lines come a few seconds after
 * the speech, like live captions on TV, because the audio is heard as it plays.
 */
internal object ShontiLiveSubs : PlaybackPcmListener {
    private const val PREFS = "shonti_live_subs"
    private const val KEY_ENABLED = "enabled"
    private const val URL = "https://shonti-nuvio.dev/api/public/hebsubs/live"

    private const val RATE = 16_000
    private const val AAC_BIT_RATE = 48_000
    private const val WINDOW = RATE / 50 // 20 ms
    private const val MIN_SAMPLES = RATE * 4
    private const val MAX_SAMPLES = RATE * 8
    private const val QUIET_WINDOWS_TO_CUT = 15 // 300 ms of quiet after at least 4 s
    private const val MIN_SPEECH_WINDOWS = 10 // 200 ms of sound, else the chunk is silence
    private const val LOUD_RMS = 0.012f
    private const val QUIET_RMS = 0.008f

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** The token of the viewer's linked Gemini key, read from the same prefs ShontiBuildService keeps it in. */
    fun token(context: Context): String? =
        context.getSharedPreferences("shonti_build", Context.MODE_PRIVATE) // ShontiBuildService PREFS
            .getString("gemini_subs_token", null) // ShontiBuildService KEY_SUBS_TOKEN
            ?.takeIf { it.isNotBlank() }

    data class Cue(val showAtMs: Long, val hideAtMs: Long, val text: String)

    sealed interface Status {
        data object Off : Status
        data object Listening : Status
        data object Working : Status
        data object NoAudio : Status
        data object NoKey : Status
        data object KeyInvalid : Status
        data object Quota : Status
        data object Offline : Status
    }

    /**
     * Where the session hears the channel from, set by the player (PlayerRuntimeControllerShontiLiveSubs), so the
     * "no audio" line can say what is really wrong instead of guessing.
     */
    enum class AudioRoute {
        /** The player's own audio (ExoPlayer), decoded to PCM while the subtitles run. */
        Player,
        /** mpv plays the picture; a silent audio-only copy of the channel is decoded for listening. */
        Shadow,
        /** mpv plays a channel that is one plain stream (not HLS/DASH): a second connection could cut it off. */
        MpvSingleStream,
        /** The silent copy could not open the channel. */
        ShadowFailed,
        /** The player still sends the sound to the receiver encoded (passthrough) after asking for PCM. */
        Passthrough,
    }

    @Volatile var audioRoute: AudioRoute = AudioRoute.Player

    private val _active = MutableStateFlow(false)
    /** True while a session runs: the player decodes the audio for it (no passthrough) and, under mpv, a copy plays. */
    val active = _active.asStateFlow()

    private val _cues = MutableStateFlow<List<Cue>>(emptyList())
    val cues = _cues.asStateFlow()
    private val _status = MutableStateFlow<Status>(Status.Off)
    val status = _status.asStateFlow()

    @Volatile private var session: Session? = null

    /** Returns a handle for [stop], so a player that closes late cannot stop the next player's session. */
    /** [subs]: send chunks for subtitle lines; off when only the live dubbing ([ShontiLiveDub]) needs the sound. */
    fun start(token: String, channel: String, subs: Boolean = true): Any {
        stop()
        val started = Session(token, channel, subs)
        session = started
        _cues.value = emptyList()
        _status.value = Status.Listening
        _active.value = true
        return started
    }

    /** Stops the session only when it is still the one [start] returned for [handle]. */
    fun stop(handle: Any?) {
        if (handle != null && session === handle) stop()
    }

    fun stop() {
        session?.close()
        session = null
        _cues.value = emptyList()
        _status.value = Status.Off
        _active.value = false
    }

    fun setChannel(channel: String) {
        val s = session ?: return
        if (s.channel != channel) ShontiLiveDub.onChannelChanged()
        s.channel = channel
    }

    /** What the guide says is on now (title, and the description when it has one), sent as context for names. */
    fun setProgramme(programme: String) {
        session?.programme = programme
    }

    override fun wantsPlaybackPcm(mediaTimeUs: Long, durationUs: Long): Boolean = session != null

    override fun onPlaybackPcm(mono: FloatArray, frames: Int, sampleRate: Int, mediaTimeUs: Long) {
        session?.feedPlayback(mono, frames, sampleRate, mediaTimeUs)
    }

    override fun onPlaybackPosition(mediaTimeUs: Long) {
        session?.onPlaybackPosition(mediaTimeUs)
    }

    // The channel's compressed audio, copied at the extractor as it downloads (AudioSyncTaps).
    fun wantsSamples(format: androidx.media3.common.Format): Boolean = session?.wantsSamples(format) == true

    fun onSample(format: androidx.media3.common.Format, timeUs: Long, data: ByteArray, offset: Int, size: Int) {
        session?.onSample(format, timeUs, data, offset, size)
    }

    fun onDiscontinuity() {
        session?.onDiscontinuity()
    }

    private fun addCues(batch: List<Cue>) {
        val now = SystemClock.elapsedRealtime()
        _cues.value = (_cues.value.filter { it.hideAtMs > now } + batch).takeLast(12)
    }

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private class Session(val token: String, @Volatile var channel: String, private val subs: Boolean) {
        @Volatile var programme: String = ""
        private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "shonti-live-subs").apply { isDaemon = true } }
        private val inFlight = AtomicInteger(0)
        @Volatile private var closed = false
        @Volatile private var pauseUntilMs = 0L
        private val recent = ArrayDeque<String>()

        // Audio-thread state.
        private var buffer = ShortArray(MAX_SAMPLES + RATE)
        private var length = 0
        private var srcRate = 0
        private var step = 1.0
        private var nextOut = 0.0
        private var srcIndex = 0L
        private var sum = 0f
        private var count = 0
        private var windowSq = 0f
        private var windowLen = 0
        private var quietRun = 0
        private var speechWindows = 0
        private var expectedTimeUs = Long.MIN_VALUE
        private var chunkStartedAtMs = 0L
        @Volatile private var lastPcmAtMs = SystemClock.elapsedRealtime()

        // Look-ahead: the channel's own audio is decoded here as it downloads, so it is heard ahead of
        // playback (subtitles can be timed to the speech) and also when the TV sends the sound to the
        // receiver still encoded (passthrough), where the player has no PCM to hand over.
        private val decoder = AudioSyncDecoder(
            analyzer = null,
            liveAnalyzer = null,
            onUnsupportedFormat = { aheadUnsupported = true },
        ) { mono, frames, rate, timeUs ->
            aheadAtMs = SystemClock.elapsedRealtime()
            feed(mono, frames, rate, timeUs)
        }
        @Volatile private var aheadUnsupported = false
        @Volatile private var aheadAtMs = 0L
        @Volatile private var aheadTrack: String? = null
        @Volatile private var aheadTrackSeenAtMs = 0L
        @Volatile private var playbackUs = Long.MIN_VALUE
        @Volatile private var playbackAtMs = 0L
        private var chunkStartUs = Long.MIN_VALUE

        fun close() {
            closed = true
            worker.shutdownNow()
            decoder.release()
        }

        /** One audio track only (a channel can carry several languages); a zap moves to the new channel's track. */
        fun wantsSamples(format: androidx.media3.common.Format): Boolean {
            if (closed || aheadUnsupported) return false
            if (!androidx.media3.common.MimeTypes.isAudio(format.sampleMimeType)) return false
            val id = format.id ?: format.sampleMimeType ?: return false
            val now = SystemClock.elapsedRealtime()
            val locked = aheadTrack
            if (locked == null || (locked != id && now - aheadTrackSeenAtMs > 2_000L)) {
                if (locked != null) decoder.discontinuity()
                aheadTrack = id
            } else if (locked != id) {
                return false
            }
            aheadTrackSeenAtMs = now
            return true
        }

        fun onSample(format: androidx.media3.common.Format, timeUs: Long, data: ByteArray, offset: Int, size: Int) {
            if (wantsSamples(format)) decoder.offer(format, timeUs, data, offset, size)
        }

        fun onDiscontinuity() {
            decoder.discontinuity()
        }

        fun onPlaybackPosition(mediaTimeUs: Long) {
            playbackUs = mediaTimeUs
            playbackAtMs = SystemClock.elapsedRealtime()
        }

        /** The player's own PCM, used only while the look-ahead copy is not arriving. */
        fun feedPlayback(mono: FloatArray, frames: Int, sampleRate: Int, mediaTimeUs: Long) {
            if (SystemClock.elapsedRealtime() - aheadAtMs < 3_000L) return
            feed(mono, frames, sampleRate, mediaTimeUs)
        }

        /** How long until playback reaches [mediaUs] (0 when it already has or is unknown). */
        private fun leadMs(mediaUs: Long): Long {
            val pos = playbackUs
            val now = SystemClock.elapsedRealtime()
            if (mediaUs == Long.MIN_VALUE || pos == Long.MIN_VALUE || now - playbackAtMs > 2_000L) return 0L
            val playingUs = pos + (now - playbackAtMs) * 1_000L
            return ((mediaUs - playingUs) / 1_000L).coerceIn(0L, 60_000L)
        }

        @Synchronized
        private fun feed(mono: FloatArray, frames: Int, sampleRate: Int, mediaTimeUs: Long) {
            if (closed || frames <= 0 || sampleRate <= 0) return
            lastPcmAtMs = SystemClock.elapsedRealtime()
            // A zap or a seek: start the chunk again rather than glue two programmes together.
            val jumped = expectedTimeUs != Long.MIN_VALUE && kotlin.math.abs(mediaTimeUs - expectedTimeUs) > 500_000L
            if (sampleRate != srcRate || jumped) resetChunk(sampleRate)
            val dub = ShontiLiveDub.wantsAudio
            expectedTimeUs = mediaTimeUs + frames * 1_000_000L / sampleRate
            if (length == 0) chunkStartedAtMs = SystemClock.elapsedRealtime()
            for (i in 0 until frames) {
                sum += mono[i]
                count++
                srcIndex++
                if (srcIndex >= nextOut) {
                    nextOut += step
                    val v = (sum / count).coerceIn(-1f, 1f)
                    sum = 0f
                    count = 0
                    if (length == 0) chunkStartUs = mediaTimeUs + i * 1_000_000L / sampleRate
                    val sample = (v * 32_767f).toInt().toShort()
                    if (dub) ShontiLiveDub.offer(sample)
                    if (length < buffer.size) buffer[length++] = sample
                    windowSq += v * v
                    if (++windowLen == WINDOW) endWindow()
                }
            }
        }

        private fun endWindow() {
            val rms = kotlin.math.sqrt(windowSq / windowLen)
            windowSq = 0f
            windowLen = 0
            if (rms >= LOUD_RMS) speechWindows++
            quietRun = if (rms < QUIET_RMS) quietRun + 1 else 0
            if ((length >= MIN_SAMPLES && quietRun >= QUIET_WINDOWS_TO_CUT) || length >= MAX_SAMPLES) cut()
        }

        private fun resetChunk(sampleRate: Int) {
            srcRate = sampleRate
            step = sampleRate.toDouble() / RATE
            srcIndex = 0L
            nextOut = step
            sum = 0f
            count = 0
            length = 0
            windowSq = 0f
            windowLen = 0
            quietRun = 0
            speechWindows = 0
        }

        private fun cut() {
            val samples = length
            val hadSpeech = speechWindows >= MIN_SPEECH_WINDOWS
            val pcm = if (hadSpeech) buffer.copyOf(samples) else null
            val startUs = chunkStartUs
            length = 0
            quietRun = 0
            speechWindows = 0
            chunkStartedAtMs = SystemClock.elapsedRealtime()
            if (pcm == null || !subs) return
            if (SystemClock.elapsedRealtime() < pauseUntilMs) return
            // Never more than two chunks waiting: an older one would come too late to be worth showing.
            if (inFlight.get() >= 2) return
            inFlight.incrementAndGet()
            try {
                worker.execute {
                    try {
                        send(pcm, startUs)
                    } finally {
                        inFlight.decrementAndGet()
                    }
                }
            } catch (_: Throwable) {
                inFlight.decrementAndGet()
            }
        }

        private fun send(pcm: ShortArray, startUs: Long) {
            if (closed) return
            val seconds = pcm.size.toDouble() / RATE
            val prev = synchronized(recent) { recent.toList() }
            if (_status.value == Status.Listening || _status.value == Status.Offline) _status.value = Status.Working
            // AAC is about a fifth of the WAV (48 KB instead of 256 KB for 8 s); WAV stays as the fallback.
            val compressed = aac(pcm)
            val body = JSONObject()
                .put("token", token)
                .put("audio", Base64.encodeToString(compressed ?: wav(pcm), Base64.NO_WRAP))
                .put("mime", if (compressed != null) "audio/aac" else "audio/wav")
                .put("seconds", seconds)
                .put("prev", JSONArray(prev))
                .put("channel", channel)
                .put("programme", programme)
                .toString()
                .toRequestBody("application/json".toMediaType())
            val sentAt = SystemClock.elapsedRealtime()
            val json = runCatching {
                ShontiLiveSubs.http.newCall(Request.Builder().url(URL).post(body).build()).execute().use { r ->
                    JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
                }
            }.getOrNull()
            if (closed) return
            if (json == null) {
                _status.value = Status.Offline
                pauseUntilMs = SystemClock.elapsedRealtime() + 5_000L
                return
            }
            when (json.optString("status")) {
                "ok" -> {
                    _status.value = Status.Working
                    val arr = json.optJSONArray("cues") ?: JSONArray()
                    val arrived = SystemClock.elapsedRealtime()
                    // Keep the pacing of the speech: each line is shown as far after the reply as it was after the
                    // start of the chunk, so the delay stays even (about the chunk length plus the reply time).
                    // Look-ahead audio has not played yet: wait until playback reaches the chunk.
                    val base = maxOf(arrived, sentAt) + leadMs(startUs)
                    val batch = (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val text = o.optString("t").trim()
                        if (text.isEmpty()) return@mapNotNull null
                        val s = (o.optDouble("s", 0.0) * 1000).toLong().coerceAtLeast(0L)
                        val e = (o.optDouble("e", s / 1000.0 + 2.0) * 1000).toLong()
                        val show = base + s
                        val hide = show + (e - s).coerceIn(1_500L, 7_000L)
                        Cue(show, hide, text)
                    }
                    if (batch.isNotEmpty()) {
                        ShontiLiveSubs.addCues(batch)
                        synchronized(recent) {
                            batch.forEach { recent.addLast(it.text) }
                            while (recent.size > 4) recent.removeFirst()
                        }
                    }
                }
                "busy" -> pauseUntilMs = SystemClock.elapsedRealtime() + json.optLong("retryMs", 5_000L).coerceIn(1_000L, 60_000L)
                else -> {
                    _status.value = when (json.optString("reason")) {
                        "no key" -> Status.NoKey
                        "key invalid" -> Status.KeyInvalid
                        "quota" -> Status.Quota
                        else -> Status.Offline
                    }
                    // A missing or spent key will not come back by itself mid-programme: stop sending.
                    if (_status.value != Status.Offline) closed = true
                    else pauseUntilMs = SystemClock.elapsedRealtime() + 10_000L
                }
            }
        }

        fun silentForMs(): Long = SystemClock.elapsedRealtime() - lastPcmAtMs

        /** [pcm] as AAC-LC in ADTS frames (what "audio/aac" means), or null when this device can't encode it. */
        private fun aac(pcm: ShortArray): ByteArray? = runCatching {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                val out = ByteArrayOutputStream(pcm.size / 4)
                val info = MediaCodec.BufferInfo()
                var offset = 0
                var inputDone = false
                var outputDone = false
                var frames = 0
                val deadline = SystemClock.elapsedRealtime() + 4_000L
                while (!outputDone) {
                    check(SystemClock.elapsedRealtime() < deadline) { "aac encoder too slow" }
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(10_000L)
                        if (index >= 0) {
                            val buffer = codec.getInputBuffer(index) ?: error("no input buffer")
                            buffer.clear()
                            val n = minOf(buffer.remaining() / 2, pcm.size - offset)
                            buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, offset, n)
                            val timeUs = offset * 1_000_000L / RATE
                            offset += n
                            inputDone = offset >= pcm.size
                            codec.queueInputBuffer(index, 0, n * 2, timeUs, if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        }
                    }
                    var index = codec.dequeueOutputBuffer(info, 10_000L)
                    while (index >= 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                            val buffer = codec.getOutputBuffer(index) ?: error("no output buffer")
                            val frame = ByteArray(info.size)
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            buffer.get(frame)
                            out.write(adtsHeader(frame.size))
                            out.write(frame)
                            frames++
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        codec.releaseOutputBuffer(index, false)
                        if (outputDone) break
                        index = codec.dequeueOutputBuffer(info, 0L)
                    }
                }
                // 1024 samples a frame: far fewer frames than that means the encoder dropped audio.
                check(frames >= pcm.size / 1024 - 2) { "aac encoder lost frames" }
                out.toByteArray()
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        }.getOrNull()

        /** ADTS header for one AAC-LC frame, 16 kHz (index 8), mono. */
        private fun adtsHeader(payload: Int): ByteArray {
            val length = payload + 7
            return byteArrayOf(
                0xFF.toByte(),
                0xF1.toByte(),
                ((1 shl 6) or (8 shl 2)).toByte(),
                ((1 shl 6) or (length shr 11)).toByte(),
                ((length shr 3) and 0xFF).toByte(),
                (((length and 7) shl 5) or 0x1F).toByte(),
                0xFC.toByte(),
            )
        }

        private fun wav(pcm: ShortArray): ByteArray {
            val dataBytes = pcm.size * 2
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
                putInt(RATE); putInt(RATE * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(dataBytes)
            }
            val out = ByteArrayOutputStream(44 + dataBytes)
            out.write(header.array())
            val data = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (v in pcm) data.putShort(v)
            out.write(data.array())
            return out.toByteArray()
        }
    }

    /** Milliseconds since the player last handed over audio, or -1 when no session runs. */
    fun silentForMs(): Long = session?.silentForMs() ?: -1L
}

/**
 * Starts the live subtitles while a Live TV channel plays with the toggle on, and draws them over the picture.
 * [active] is true only on Live TV (not catch-up of a film, not VOD).
 */
@Composable
internal fun ShontiLiveSubsHost(active: Boolean, channelName: String, programme: String = "") {
    val context = LocalContext.current
    val subsEnabled = remember { ShontiLiveSubs.isEnabled(context) }
    val dubEnabled by remember { ShontiLiveDub.enabledState(context) }.collectAsState()
    val token = remember { ShontiLiveSubs.token(context) }
    val running = active && (subsEnabled || dubEnabled)
    DisposableEffect(running) {
        val handle = if (running && token != null) ShontiLiveSubs.start(token, channelName, subs = subsEnabled) else null
        onDispose { ShontiLiveSubs.stop(handle) }
    }
    // The dub follows its own toggle (also in the player's audio menu) without restarting the subtitles.
    DisposableEffect(running, dubEnabled) {
        val dubHandle = if (running && dubEnabled && token != null) ShontiLiveDub.start(context, token) else null
        onDispose { ShontiLiveDub.stop(dubHandle) }
    }
    LaunchedEffect(channelName) { ShontiLiveSubs.setChannel(channelName) }
    LaunchedEffect(programme, running) { ShontiLiveSubs.setProgramme(programme) }
    if (!running) return

    val cues by ShontiLiveSubs.cues.collectAsState()
    val status by ShontiLiveSubs.status.collectAsState()
    val dubStatus by ShontiLiveDub.status.collectAsState()
    val pictureHold by ShontiLiveDub.pictureHold.collectAsState()
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    var noAudio by remember { mutableStateOf(false) }
    var route by remember { mutableStateOf(ShontiLiveSubs.audioRoute) }
    // Wake only when a line has to appear or go (else once a second for the status), not 7 times a second.
    LaunchedEffect(cues) {
        while (true) {
            val t = SystemClock.elapsedRealtime()
            now = t
            noAudio = ShontiLiveSubs.silentForMs() > 15_000L
            route = ShontiLiveSubs.audioRoute
            val nextChange = cues.minOfOrNull { cue ->
                when {
                    cue.showAtMs > t -> cue.showAtMs
                    cue.hideAtMs > t -> cue.hideAtMs
                    else -> Long.MAX_VALUE
                }
            } ?: Long.MAX_VALUE
            delay((nextChange - t).coerceIn(30L, 1_000L))
        }
    }
    // The status line shows for a few seconds when it changes (owner 2026-12-18: a line that never goes away
    // covers the match), then hides until something else changes.
    var statusShownAt by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(status, noAudio, route, dubStatus) { statusShownAt = SystemClock.elapsedRealtime() }
    val statusFresh = now - statusShownAt < 8_000L
    val statusText: String? = if (pictureHold > 0) {
        context.getString(R.string.shonti_live_dub_sync_holding, pictureHold)
    } else if (!statusFresh) null else when {
        token == null -> context.getString(R.string.shonti_live_subs_need_key)
        noAudio -> context.getString(
            when (route) {
                ShontiLiveSubs.AudioRoute.Passthrough -> R.string.shonti_live_subs_no_audio_passthrough
                ShontiLiveSubs.AudioRoute.MpvSingleStream -> R.string.shonti_live_subs_no_audio_mpv
                ShontiLiveSubs.AudioRoute.ShadowFailed -> R.string.shonti_live_subs_no_audio_copy_failed
                else -> R.string.shonti_live_subs_no_audio
            }
        )
        dubEnabled && dubStatus != ShontiLiveDub.Status.Off && dubStatus != ShontiLiveDub.Status.Connecting -> when (dubStatus) {
            ShontiLiveDub.Status.Dubbing -> context.getString(R.string.shonti_live_dub_on)
            ShontiLiveDub.Status.Quota -> context.getString(R.string.shonti_live_dub_quota)
            ShontiLiveDub.Status.DailyLimit -> context.getString(R.string.shonti_live_dub_daily_limit, ShontiLiveDub.DAILY_MINUTES)
            ShontiLiveDub.Status.KeyInvalid -> context.getString(R.string.shonti_live_subs_key_invalid)
            ShontiLiveDub.Status.NoKey -> context.getString(R.string.shonti_live_subs_need_key)
            else -> context.getString(R.string.shonti_live_dub_failed)
        }
        !subsEnabled -> null
        status == ShontiLiveSubs.Status.NoKey -> context.getString(R.string.shonti_live_subs_need_key)
        status == ShontiLiveSubs.Status.KeyInvalid -> context.getString(R.string.shonti_live_subs_key_invalid)
        status == ShontiLiveSubs.Status.Quota -> context.getString(R.string.shonti_live_subs_quota)
        status == ShontiLiveSubs.Status.Offline -> context.getString(R.string.shonti_live_subs_offline)
        status == ShontiLiveSubs.Status.Listening && now - statusShownAt < 6_000L ->
            context.getString(R.string.shonti_live_subs_listening)
        else -> null
    }
    val visible = cues.filter { now >= it.showAtMs && now < it.hideAtMs }.takeLast(2)

    Box(modifier = Modifier.fillMaxSize().zIndex(2.5f)) {
        if (statusText != null) {
            Text(
                text = statusText,
                color = Color.White,
                fontSize = 15.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 32.dp, top = 24.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        if (visible.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 96.dp, end = 96.dp, bottom = 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                visible.forEach { cue ->
                    Text(
                        text = cue.text,
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
