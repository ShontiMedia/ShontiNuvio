package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * Shonti live TV AI dubbing ("דיבוב לייב (AI)", owner 2026-12-18): the channel's sound, as the live subtitles hear
 * it (16 kHz mono, [ShontiLiveSubs] hands every sample over), streams to Gemini Live Translate, and the Hebrew voice
 * it sends back plays over the channel while the channel itself is turned down (the player loop ducks it).
 *
 * Only on the viewer's own Gemini key: shonti-nuvio.dev mints a short single-use Live token on that key, so the key
 * never reaches the TV. Kept free (owner): the first quota error stops the dubbing for the rest of the programme
 * (a key without billing in Google simply runs out), never retried, and a daily cap of minutes per device on top.
 */
internal object ShontiLiveDub {
    private const val TAG = "ShontiLiveDub"
    private const val PREFS = "shonti_live_dub"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_VOICE = "voice"
    /** Up to build 514 the only choice was a switch for [Voices.Speaker]. */
    private const val KEY_SPEAKER_VOICE = "speaker_voice"
    private const val KEY_SYNC_PICTURE = "sync_picture"
    private const val KEY_SYNC_TRIM = "sync_trim_seconds"
    private const val KEY_DAY = "day"
    private const val KEY_SECONDS = "seconds"
    private const val TOKEN_URL = "https://shonti-nuvio.dev/api/public/hebsubs/live-dub-token"
    private const val WS_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained"

    const val DAILY_MINUTES = 60
    private const val IN_RATE = 16_000
    private const val OUT_RATE = 24_000
    private const val CHUNK = IN_RATE / 10 // 100 ms, as the Live API asks
    /** How loud the channel stays under the dub (0..1). */
    const val DUCK = 0.25f

    sealed interface Status {
        data object Off : Status
        data object Connecting : Status
        data object Dubbing : Status
        data object NoKey : Status
        data object KeyInvalid : Status
        data object Quota : Status
        data object DailyLimit : Status
        data object Failed : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Off)
    val status = _status.asStateFlow()

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    @Volatile private var enabledFlow: MutableStateFlow<Boolean>? = null

    /** The setting as a flow, so the player's audio menu toggle starts and stops the dub right away. */
    fun enabledState(context: Context): kotlinx.coroutines.flow.StateFlow<Boolean> =
        enabledFlow ?: MutableStateFlow(isEnabled(context)).also { enabledFlow = it }

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
        (enabledFlow ?: MutableStateFlow(on).also { enabledFlow = it }).value = on
    }

    /**
     * Who speaks the Hebrew. A fixed voice speaks for everyone (Google allows one per session); [Speaker] copies each
     * speaker instead, sometimes with their foreign accent or the wrong voice. [id] is what the server knows it by,
     * null = the server's default.
     */
    enum class Voices(val id: String?) { Default(null), YoungWoman("young_woman"), Man("man"), Speaker("speaker") }

    /** Read at the next connection (the next channel). */
    fun voice(context: Context): Voices {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_VOICE, null)
            ?: return if (prefs.getBoolean(KEY_SPEAKER_VOICE, false)) Voices.Speaker else Voices.Default
        return Voices.entries.firstOrNull { it.name == saved } ?: Voices.Default
    }

    fun setVoice(context: Context, voice: Voices) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_VOICE, voice.name).apply()
    }

    const val SYNC_TRIM_DEFAULT = 0
    const val SYNC_TRIM_MIN = -5
    const val SYNC_TRIM_MAX = 5

    /**
     * Where the voice would come after the speech on screen, holds the picture back once per channel by the
     * difference (user idea, owner 2026-12-25). Off by default: the viewer then watches that much more behind the live
     * broadcast. Where the voice would come first, it simply waits ([setLead]), whatever this says.
     */
    fun isSyncPicture(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SYNC_PICTURE, false)

    fun setSyncPicture(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SYNC_PICTURE, on).apply()
    }

    /** The viewer's own correction in seconds: above 0 the voice comes later, below 0 earlier. */
    fun syncTrim(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_SYNC_TRIM, SYNC_TRIM_DEFAULT)
            .coerceIn(SYNC_TRIM_MIN, SYNC_TRIM_MAX)

    fun setSyncTrim(context: Context, seconds: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_SYNC_TRIM, seconds.coerceIn(SYNC_TRIM_MIN, SYNC_TRIM_MAX)).apply()
    }

    /** How long each piece of the voice waits before it is played, so it doesn't come before the picture. */
    @Volatile private var voiceDelayMs = 0L

    /**
     * The sound the dub hears runs [leadMs] ahead of the picture (null: not known, the voice plays as it arrives).
     * Small changes are left alone, each one would be a gap or a rush in the voice.
     */
    fun setLead(context: Context, leadMs: Long?) {
        val wanted = if (leadMs == null) 0L else ShontiLiveDubSync.voiceDelayMs(leadMs, syncTrim(context))
        if (leadMs != null && kotlin.math.abs(wanted - voiceDelayMs) < ShontiLiveDubSync.STEP_MS) return
        if (wanted != voiceDelayMs) Log.i(TAG, "live dub: sound ${leadMs}ms ahead of the picture, voice waits ${wanted}ms")
        voiceDelayMs = wanted
    }

    /** Seconds the picture is being held back right now (0 = not), for the line on the screen. */
    val pictureHold = MutableStateFlow(0)

    /** Whether the channel should be turned down now: dubbing is connected and running. */
    val ducking: Boolean get() = session?.let { !it.closed && _status.value == Status.Dubbing } == true

    @Volatile private var session: Session? = null

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    fun start(context: Context, token: String): Any {
        stop()
        val started = Session(context.applicationContext, token)
        session = started
        _status.value = Status.Connecting
        started.open()
        return started
    }

    fun stop(handle: Any?) {
        if (handle != null && session === handle) stop()
    }

    fun stop() {
        session?.close()
        session = null
        _status.value = Status.Off
    }

    /** A zap: the next sentence belongs to another channel, start a fresh Live session. */
    fun onChannelChanged() {
        session?.reconnect(resetTries = true)
    }

    /** One 16 kHz mono sample from the live subtitles' resampler (audio thread). */
    fun offer(sample: Short) {
        session?.offer(sample)
    }

    val wantsAudio: Boolean get() = session?.let { !it.closed } == true

    /** A piece of the Hebrew voice and when it arrived. */
    private class Voice(val pcm: ByteArray, val arrivedMs: Long, val generation: Int)

    private class Session(private val context: Context, private val token: String) {
        @Volatile var closed = false
        @Volatile private var socket: WebSocket? = null
        @Volatile private var ready = false
        private var tries = 0
        /** Goes up on every zap: a piece of the previous channel that is still waiting is dropped. */
        @Volatile private var generation = 0
        private val chunk = ShortArray(CHUNK)
        private var chunkLength = 0
        private val outgoing = LinkedBlockingQueue<ShortArray>(50)
        private val playback = LinkedBlockingQueue<Voice>(1500)
        private var sentSamplesToday = 0L
        private val sender = Thread({ sendLoop() }, "shonti-live-dub-send").apply { isDaemon = true }
        private val player = Thread({ playLoop() }, "shonti-live-dub-play").apply { isDaemon = true }

        init {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val today = LocalDate.now().toString()
            if (prefs.getString(KEY_DAY, null) != today) {
                prefs.edit().putString(KEY_DAY, today).putLong(KEY_SECONDS, 0L).apply()
            }
            sentSamplesToday = prefs.getLong(KEY_SECONDS, 0L) * IN_RATE
            sender.start()
            player.start()
        }

        fun open() {
            if (closed) return
            if (sentSamplesToday >= DAILY_MINUTES * 60L * IN_RATE) {
                finish(Status.DailyLimit)
                return
            }
            Thread({ connect() }, "shonti-live-dub-connect").apply { isDaemon = true }.start()
        }

        fun reconnect(resetTries: Boolean, keepVoice: Boolean = false) {
            if (closed) return
            if (resetTries) tries = 0
            ready = false
            socket?.close(1000, "next")
            socket = null
            if (!keepVoice) {
                generation++
                playback.clear()
            }
            if (session === this && _status.value == Status.Dubbing) _status.value = Status.Connecting
            open()
        }

        private fun connect() {
            if (closed) return
            if (++tries > 4) {
                finish(Status.Failed)
                return
            }
            // The server locks the voice into the Live token, so the choice goes with the token request.
            val body = JSONObject().put("token", token)
                .apply { voice(context).id?.let { put("voice", it) } }
                .toString().toRequestBody("application/json".toMediaType())
            val json = runCatching {
                http.newCall(Request.Builder().url(TOKEN_URL).post(body).build()).execute().use { r ->
                    JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
                }
            }.getOrNull()
            if (closed) return
            when (json?.optString("status")) {
                "ok" -> Unit
                "not_wanted" -> {
                    finish(
                        when (json.optString("reason")) {
                            "no key" -> Status.NoKey
                            "key invalid" -> Status.KeyInvalid
                            "quota" -> Status.Quota
                            else -> Status.Failed
                        }
                    )
                    return
                }
                else -> {
                    SystemClock.sleep(json?.optLong("retryMs", 10_000L)?.coerceIn(2_000L, 60_000L) ?: 10_000L)
                    connect()
                    return
                }
            }
            val accessToken = json.optString("accessToken")
            val model = json.optString("model").ifBlank { "gemini-4-live-translate" }
            // Which voice the server locked in, for a report about the voice (older servers don't say).
            Log.i(TAG, "live dub: asked for ${voice(context).id ?: "default"} voice, got ${json.optString("voice").ifBlank { "?" }}")
            val request = Request.Builder().url("$WS_URL?access_token=$accessToken").build()
            socket = http.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(setup(model).toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (webSocket === socket) onServerMessage(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                    if (webSocket === socket) onServerMessage(bytes.utf8())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    if (webSocket === socket) onEnded(code, reason)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket === socket) onEnded(response?.code ?: -1, t.message.orEmpty())
                }
            })
        }

        private fun setup(model: String): JSONObject {
            val generation = JSONObject()
                .put("responseModalities", org.json.JSONArray().put("AUDIO"))
                .put(
                    "translationConfig",
                    JSONObject().put("targetLanguageCode", "he").put("echoTargetLanguage", false),
                )
            return JSONObject().put(
                "setup",
                JSONObject()
                    .put("model", "models/$model")
                    .put("generationConfig", generation)
                    .put("outputAudioTranscription", JSONObject()),
            )
        }

        private fun onServerMessage(text: String) {
            val json = runCatching { JSONObject(text) }.getOrNull() ?: return
            if (json.has("setupComplete")) {
                ready = true
                tries = 0
                if (session === this) _status.value = Status.Dubbing
                return
            }
            if (json.has("goAway")) {
                // The session is about to end (time limit): open the next one now so the voice carries on.
                reconnect(resetTries = true, keepVoice = true)
                return
            }
            val parts = json.optJSONObject("serverContent")?.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return
            for (i in 0 until parts.length()) {
                val data = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data").orEmpty()
                if (data.isNotEmpty()) {
                    val pcm = runCatching { Base64.decode(data, Base64.DEFAULT) }.getOrNull() ?: continue
                    val voice = Voice(pcm, SystemClock.elapsedRealtime(), generation)
                    if (!playback.offer(voice)) {
                        // Far behind: drop the oldest second rather than drift further from the picture.
                        repeat(10) { playback.poll() }
                        playback.offer(voice)
                    }
                }
            }
        }

        private fun onEnded(code: Int, reason: String) {
            if (closed) return
            Log.w(TAG, "live dub session ended: $code $reason")
            ready = false
            socket = null
            val r = reason.lowercase()
            when {
                // Free tier spent (or billing quota): stop, never retry (owner: keep it free).
                "quota" in r || "exhaust" in r || code == 429 -> finish(Status.Quota)
                "api key" in r || "permission" in r || code == 401 || code == 403 -> finish(Status.KeyInvalid)
                else -> {
                    SystemClock.sleep(2_000L)
                    if (!closed) connect()
                }
            }
        }

        fun offer(sample: Short) {
            if (closed || !ready) return
            chunk[chunkLength++] = sample
            if (chunkLength == CHUNK) {
                chunkLength = 0
                outgoing.offer(chunk.copyOf())
            }
        }

        private fun sendLoop() {
            val bytes = ByteBuffer.allocate(CHUNK * 2).order(ByteOrder.LITTLE_ENDIAN)
            var unsaved = 0L
            while (!closed) {
                val pcm = runCatching { outgoing.poll(500, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
                val ws = socket ?: continue
                if (!ready) continue
                bytes.clear()
                pcm.forEach { bytes.putShort(it) }
                val audio = JSONObject()
                    .put("data", Base64.encodeToString(bytes.array(), 0, pcm.size * 2, Base64.NO_WRAP))
                    .put("mimeType", "audio/pcm;rate=$IN_RATE")
                ws.send(JSONObject().put("realtimeInput", JSONObject().put("audio", audio)).toString())
                sentSamplesToday += pcm.size
                unsaved += pcm.size
                if (unsaved >= IN_RATE * 10L) {
                    unsaved = 0
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putLong(KEY_SECONDS, sentSamplesToday / IN_RATE).apply()
                }
                if (sentSamplesToday >= DAILY_MINUTES * 60L * IN_RATE) finish(Status.DailyLimit)
            }
        }

        private fun playLoop() {
            val minBuffer = AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(OUT_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBuffer, OUT_RATE)) // about half a second
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrElse {
                Log.w(TAG, "no audio track for the dub", it)
                finish(Status.Failed)
                return
            }
            try {
                track.play()
                while (!closed) {
                    val voice = runCatching { playback.poll(500, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
                    while (!closed && voice.generation == generation) {
                        val left = voice.arrivedMs + voiceDelayMs - SystemClock.elapsedRealtime()
                        if (left <= 0) break
                        runCatching { Thread.sleep(left.coerceAtMost(100L)) }
                    }
                    if (closed || voice.generation != generation) continue
                    track.write(voice.pcm, 0, voice.pcm.size)
                }
            } finally {
                runCatching { track.stop() }
                track.release()
            }
        }

        private fun finish(status: Status) {
            if (session === this) _status.value = status
            close()
        }

        fun close() {
            if (closed) return
            closed = true
            ready = false
            runCatching {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putLong(KEY_SECONDS, sentSamplesToday / IN_RATE).apply()
            }
            socket?.close(1000, "stop")
            socket = null
            outgoing.clear()
            playback.clear()
            sender.interrupt()
            player.interrupt()
        }
    }
}
