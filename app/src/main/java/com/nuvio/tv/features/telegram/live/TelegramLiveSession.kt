package com.nuvio.tv.features.telegram.live

import android.util.Log
import com.nuvio.tv.features.telegram.TelegramApiException
import com.nuvio.tv.features.telegram.TelegramClient
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi

/**
 * ShontiNuvio: plays one channel's Telegram live broadcast. Joins the broadcast (muted, as a viewer, through the
 * viewer's own Telegram account), reads it one second at a time and keeps the last seconds as HLS segments for
 * the player. Telegram streams a channel's "live stream" (RTMP) as files, so no call engine is needed; an ordinary
 * voice/video chat needs WebRTC and is reported as unsupported. Ends itself when nothing asked for it for a while.
 * Follows StreamGram's live-tv branch (GPL-3.0): same timing, buffer sizes and recovery.
 */
class TelegramLiveSession(val chatId: Long, private val scope: CoroutineScope) {
    class Segment(val sequence: Long, val epoch: Int, val media: ByteArray)

    val id: String = ByteArray(9).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private val lock = Any()
    private val segments = ArrayList<Segment>()
    private val retired = ArrayList<Pair<Segment, Long>>()
    private val inits = HashMap<Int, ByteArray>()
    private val ready = CompletableDeferred<Unit>()
    @Volatile var touchedAt = System.currentTimeMillis()
        private set
    @Volatile var ended = false
        private set
    @Volatile var failure: String? = null
        private set
    private var job: Job? = null

    fun start() {
        job = scope.launch { run() }
    }

    fun touch() {
        touchedAt = System.currentTimeMillis()
    }

    fun stop() {
        ended = true
        job?.cancel()
        if (!ready.isCompleted) ready.completeExceptionally(IllegalStateException(failure ?: "stopped"))
    }

    /** Waits until enough seconds are buffered; false when the broadcast cannot be played. */
    suspend fun awaitReady(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { runCatching { ready.await() }.isSuccess } ?: false

    fun playlist(): String? {
        touch()
        val current = synchronized(lock) { pruneLocked(); segments.toList() }
        if (current.isEmpty()) return null
        val lines = arrayListOf(
            "#EXTM3U", "#EXT-X-VERSION:7", "#EXT-X-TARGETDURATION:1",
            "#EXT-X-START:TIME-OFFSET=-$STARTUP_SEGMENTS.000,PRECISE=NO",
            "#EXT-X-MEDIA-SEQUENCE:${current.first().sequence}",
            "#EXT-X-DISCONTINUITY-SEQUENCE:${current.first().epoch}",
        )
        var epoch: Int? = null
        for (segment in current) {
            if (epoch != segment.epoch) {
                if (epoch != null) lines += "#EXT-X-DISCONTINUITY"
                lines += "#EXT-X-MAP:URI=\"$id/init-${segment.epoch}.mp4\""
                epoch = segment.epoch
            }
            lines += "#EXTINF:1.000,"
            lines += "$id/segment-${segment.sequence}.m4s"
        }
        return lines.joinToString("\n", postfix = "\n")
    }

    fun asset(name: String): ByteArray? {
        touch()
        synchronized(lock) {
            pruneLocked()
            INIT.matchEntire(name)?.let { return inits[it.groupValues[1].toInt()] }
            SEGMENT.matchEntire(name)?.let { match ->
                val sequence = match.groupValues[1].toLong()
                return segments.firstOrNull { it.sequence == sequence }?.media
                    ?: retired.firstOrNull { it.first.sequence == sequence }?.first?.media
            }
        }
        return null
    }

    private fun pruneLocked() {
        val now = System.currentTimeMillis()
        retired.removeAll { it.second <= now }
        val epochs = segments.mapTo(HashSet()) { it.epoch } + retired.map { it.first.epoch }
        inits.keys.retainAll(epochs)
    }

    private fun publish(segment: Segment, init: ByteArray) {
        synchronized(lock) {
            inits[segment.epoch] = init
            segments += segment
            var bytes = segments.sumOf { it.media.size }
            while (segments.size > PLAYLIST_SEGMENTS || bytes > MAX_PLAYLIST_BYTES) {
                val old = segments.removeAt(0)
                bytes -= old.media.size
                // Kept a little longer: a player may still fetch it from the previous playlist (RFC 8216 6.2.2).
                retired += old to System.currentTimeMillis() + RETIRED_SEGMENT_MS
            }
            pruneLocked()
            if (segments.size >= STARTUP_SEGMENTS && !ready.isCompleted) ready.complete(Unit)
        }
    }

    private fun bufferedTooMuch(): Boolean = synchronized(lock) {
        segments.size + retired.size >= MAX_BUFFERED_SEGMENTS
    }

    private suspend fun request(function: TdApi.Function<out TdApi.Object>, timeoutMs: Long = REQUEST_TIMEOUT_MS): TdApi.Object =
        TelegramClient.sendRequest(function, timeoutMs) ?: throw TelegramApiException("TIMEOUT")

    private suspend fun run() {
        var groupCallId = 0
        var joined = false
        try {
            val call = TelegramLive.broadcast(chatId)
            if (call == null || call.state != TelegramLive.State.Live) {
                failure = call?.state?.name ?: "Offline"
                throw IllegalStateException("Broadcast not live: $failure")
            }
            groupCallId = call.groupCallId

            suspend fun join() {
                val ssrc = SecureRandom().nextInt(0x7ffffffe) + 1
                val payload = """{"ssrc":$ssrc,"ufrag":"${hex(8)}","pwd":"${hex(16)}","fingerprints":[]}"""
                val params = TdApi.GroupCallJoinParameters(ssrc, payload, true, false)
                val answer = request(TdApi.JoinVideoChat(groupCallId, null, params, ""), JOIN_TIMEOUT_MS) as? TdApi.Text
                joined = true
                val text = answer?.text.orEmpty()
                if (text.isNotBlank() && !text.contains("\"stream\"") && !text.contains("\"rtmp\"")) {
                    Log.w(TAG, "Live broadcast of $chatId answered without a stream: ${text.take(120)}")
                }
            }
            join()

            var timeMs = 0L
            var nextChunkAt = 0L
            var sequence = 0L
            var epoch = 0
            var signature = ""
            var needsKeyframe = true
            var lastProgress = System.currentTimeMillis()
            var resyncs = 0
            while (scope.isActive && !ended) {
                if (System.currentTimeMillis() - touchedAt > IDLE_STOP_MS) {
                    Log.d(TAG, "Live broadcast of $chatId: nobody watching, leaving")
                    break
                }
                if (bufferedTooMuch()) {
                    delay(100)
                    lastProgress = System.currentTimeMillis()
                    continue
                }
                try {
                    if (System.currentTimeMillis() - lastProgress > STALL_MS) throw IllegalStateException("Live publisher stalled")
                    if (timeMs == 0L) {
                        val streams = request(TdApi.GetGroupCallStreams(groupCallId)) as? TdApi.GroupCallStreams
                        val video = streams?.streams?.firstOrNull { it.channelId == 1 } ?: streams?.streams?.firstOrNull()
                        timeMs = video?.let { (it.timeOffset / 1000) * 1000 - SOURCE_BUFFER_MS } ?: 0L
                        if (timeMs <= 0L) {
                            timeMs = 0L
                            delay(1000)
                            continue
                        }
                        // The source's own clock against ours, not the device's absolute time.
                        nextChunkAt = System.currentTimeMillis() - SOURCE_BUFFER_MS + 1000 + CHUNK_PUBLISH_MARGIN_MS
                    }
                    val wait = nextChunkAt - System.currentTimeMillis()
                    if (wait > 0) delay(wait)
                    val data = request(
                        TdApi.GetGroupCallStreamSegment(groupCallId, timeMs, 0, 1, TdApi.GroupCallVideoQualityFull())
                    ) as? TdApi.Data ?: throw IllegalStateException("Live resynchronization required")
                    val part = TelegramLiveRemuxer.remux(data.data, sequence)
                    if (signature.isNotEmpty() && part.signature != signature) {
                        epoch++
                        needsKeyframe = true
                    }
                    signature = part.signature
                    timeMs += 1000
                    nextChunkAt += 1000
                    if (needsKeyframe && !part.startsWithKeyframe) continue
                    needsKeyframe = false
                    publish(Segment(sequence, epoch, part.media), part.init)
                    sequence++
                    lastProgress = System.currentTimeMillis()
                    resyncs = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: UnsupportedLiveMediaException) {
                    failure = "Unsupported"
                    throw e
                } catch (e: Exception) {
                    val code = (e as? TelegramApiException)?.message.orEmpty()
                    if (code.contains("TIME_TOO_BIG") || code.startsWith("FLOOD_WAIT") || code.contains("Too Many Requests")) {
                        // Not published yet: try the same second again shortly.
                        nextChunkAt = System.currentTimeMillis() + NOT_READY_RETRY_MS
                        continue
                    }
                    Log.w(TAG, "Live broadcast of $chatId resynchronizing (${resyncs + 1}): ${e.message}")
                    if (++resyncs > 3) throw IllegalStateException("Live resynchronization failed")
                    val rejoin = code.contains("GROUPCALL_JOIN_MISSING") || code.contains("GROUPCALL_FORBIDDEN") ||
                        code.contains("not joined", ignoreCase = true)
                    if (rejoin) {
                        join()
                        lastProgress = System.currentTimeMillis()
                        continue
                    }
                    if (code.isNotEmpty() && code != "TIMEOUT") {
                        val current = TelegramLive.broadcast(chatId)
                        if (current == null || current.state != TelegramLive.State.Live || current.groupCallId != groupCallId) {
                            failure = current?.state?.name ?: "Offline"
                            throw IllegalStateException("Broadcast changed")
                        }
                    }
                    timeMs = 0L
                    epoch++
                    needsKeyframe = true
                    lastProgress = System.currentTimeMillis()
                    delay(1000)
                }
            }
        } catch (e: CancellationException) {
            // Stopped.
        } catch (e: Exception) {
            if (failure == null) failure = e.message ?: "Unavailable"
            Log.w(TAG, "Live broadcast of $chatId stopped: ${e.message}")
        } finally {
            ended = true
            if (!ready.isCompleted) ready.completeExceptionally(IllegalStateException(failure ?: "ended"))
            if (joined && groupCallId != 0) {
                withContext(NonCancellable) {
                    runCatching { TelegramClient.sendRequest(TdApi.LeaveGroupCall(groupCallId), 5_000L) }
                }
            }
            TelegramLive.sessionEnded(this)
        }
    }

    private fun hex(bytes: Int) = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    companion object {
        private const val TAG = "TelegramLive"
        const val PLAYLIST_SEGMENTS = 12
        const val STARTUP_SEGMENTS = 4
        private const val SOURCE_BUFFER_MS = 8_000L
        private const val CHUNK_PUBLISH_MARGIN_MS = 250L
        private const val NOT_READY_RETRY_MS = 500L
        private const val RETIRED_SEGMENT_MS = (PLAYLIST_SEGMENTS + 1) * 1000L
        private const val MAX_BUFFERED_SEGMENTS = 48
        private const val MAX_PLAYLIST_BYTES = 12 * 1024 * 1024
        private const val STALL_MS = 15_000L
        private const val IDLE_STOP_MS = 30_000L
        private const val REQUEST_TIMEOUT_MS = 10_000L
        private const val JOIN_TIMEOUT_MS = 15_000L
        private val INIT = Regex("""init-(\d+)\.mp4""")
        private val SEGMENT = Regex("""segment-(\d+)\.m4s""")
    }
}
