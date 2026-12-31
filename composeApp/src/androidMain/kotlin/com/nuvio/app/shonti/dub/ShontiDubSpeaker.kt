package com.nuvio.app.shonti.dub

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * One dubbed playback: a voice thread prepares the next lines ahead of the film, an audio thread plays each at
 * its time and lowers the film meanwhile. Clips live in memory only, around the current position.
 */
internal class ShontiDubSpeaker(
    private val directory: File,
    private val pitch: ShontiDubPitch,
    /** The man/woman model's graph, see [ShontiDubModels.SEX_GRAPH]. */
    private val sexGraph: () -> InputStream,
    private val onActivity: (ShontiDubActivity) -> Unit,
) {
    private class Clip(val line: ShontiDubLine, val slotMs: Long, val samples: ShortArray)
    private class Playing(val samples: ShortArray, var at: Int = 0) {
        val leftMs get() = (samples.size - at) * 1_000L / ShontiDubSynth.SAMPLE_RATE
    }

    private class Script(
        val lines: List<ShontiDubLine>,
        val voices: ShontiDubVoices,
        val duck: (Float) -> Unit,
    ) {
        val clips = ConcurrentHashMap<Int, Clip>()

        fun slotMs(at: Int): Long {
            val line = lines[at]
            val next = lines.getOrNull(at + 1)?.startMs ?: Long.MAX_VALUE
            return maxOf(next - 50, line.endMs).coerceAtMost(line.endMs + 1_500) - line.startMs
        }

        /** The first line that ends after [positionMs]. */
        fun firstAt(positionMs: Long): Int {
            var low = 0
            var high = lines.size
            while (low < high) {
                val middle = (low + high) ushr 1
                if (lines[middle].endMs <= positionMs) low = middle + 1 else high = middle
            }
            return low
        }
    }

    @Volatile private var script: Script? = null
    @Volatile private var stopped = false
    @Volatile private var playing = false
    @Volatile private var speed = 1f
    @Volatile private var jumps = 0
    private val clock = Any()
    private var anchorMs = 0L
    private var anchorAt = 0L
    private val main = Handler(Looper.getMainLooper())

    fun start() {
        Thread(::prepare, "ShontiDubVoice").apply { isDaemon = true }.start()
        Thread(::play, "ShontiDubAudio").apply { isDaemon = true }.start()
    }

    fun stop() {
        stopped = true
    }

    fun speak(lines: List<ShontiDubLine>, voices: ShontiDubVoices, duck: (Float) -> Unit) {
        val old = script
        val next = Script(lines, voices, duck)
        // A sync change moves the lines but not their words: speech that still fits is kept.
        if (old != null && old.voices == voices) {
            for ((index, clip) in old.clips) {
                if (lines.getOrNull(index)?.text == clip.line.text && abs(next.slotMs(index) - clip.slotMs) < 250) {
                    next.clips[index] = clip
                }
            }
        }
        script = next
    }

    fun position(positionMs: Long, playing: Boolean, speed: Float) = synchronized(clock) {
        val expected = nowMs()
        val drift = positionMs - expected
        this.playing = playing
        this.speed = speed.coerceIn(0.25f, 4f)
        if (abs(drift) > JUMP_MS) {
            jumps++
            anchorMs = positionMs
        } else {
            // Reports come a few times a second; follow them gently, so speech doesn't start in jerks.
            anchorMs = expected + if (playing) drift / 3 else drift
        }
        anchorAt = SystemClock.elapsedRealtime()
    }

    private fun nowMs(): Long = synchronized(clock) {
        if (!playing) anchorMs else anchorMs + ((SystemClock.elapsedRealtime() - anchorAt) * speed).toLong()
    }

    private fun prepare() {
        // Above the "background" class on purpose: Android keeps that one on the slow cores.
        Process.setThreadPriority(5)
        var synth: ShontiDubSynth? = null
        var prints: ShontiDubSession? = null
        var sex: ShontiDubSession? = null
        try {
            onActivity(ShontiDubActivity.LOADING)
            synth = ShontiDubSynth(directory)
            val model = ShontiDubSession(File(directory, ShontiDubModels.VOICE_PRINT), 2).also { prints = it }
            val graph = File(directory, ShontiDubModels.SEX_GRAPH)
            sexGraph().use { input -> graph.outputStream().use(input::copyTo) }
            val sexes = ShontiDubSession(graph, 2).also { sex = it }
            fun ShontiDubSession.hear(mel: FloatArray, frames: Int, output: String) =
                run(arrayOf(output), ShontiDubSession.Tensor("x", mel, 1, frames.toLong(), ShontiDubMel.BANDS.toLong()))[0]
            val ear = ShontiDubEar(
                pitch,
                print = { mel, frames -> model.hear(mel, frames, "embedding") },
                sex = { mel, frames -> sexes.hear(mel, frames, "sex").let { it[1] - it[0] } },
            )
            if (stopped) return
            onActivity(ShontiDubActivity.SPEAKING)
            var lastVoice = ShontiDubGender.UNKNOWN
            var failures = 0
            while (!stopped) {
                val current = script
                val now = nowMs()
                val at = current?.let { nextToPrepare(it, now) } ?: -1
                if (current == null || at < 0) {
                    Thread.sleep(150)
                    continue
                }
                val line = current.lines[at]
                // The sound of the lines around, as far as it was heard, also tells who is being spoken to.
                val from = (at - 4).coerceAtLeast(0)
                val near = current.lines.subList(from, (at + 5).coerceAtMost(current.lines.size))
                // Everything heard so far, so lines of the same person help each other. A few at a time: after a
                // jump the next line must not wait for all of them.
                var fresh = 0
                for (index in from until current.lines.size) {
                    val ahead = current.lines[index]
                    if (ahead.startMs > now + LISTEN_MS || fresh >= 6 || stopped) break
                    if (ear.listen(ahead)) fresh++
                }
                ear.align(current.lines)
                val genders = near.map(ear::gender)
                val heard = genders[at - from]
                val speaker = ShontiDubPitch.speaker(near, genders, at - from, lastVoice)
                val listener = ShontiDubPitch.listener(near, genders, at - from)
                lastVoice = speaker
                val chosen = if (speaker == ShontiDubGender.WOMAN) current.voices.woman else current.voices.man
                val voice = if (current.voices.perCharacter) ear.voice(line, current.lines, speaker, chosen) else chosen
                val slot = current.slotMs(at)
                val samples = try {
                    synth.speak(synth.pronounce(line.text, voice.gender, listener), voice, slot / 1_000f)
                        .also { failures = 0 }
                } catch (failure: RuntimeException) {
                    // One odd line stays silent; a voice that keeps failing stops the dub.
                    if (++failures >= 3) throw failure
                    ShortArray(0)
                }
                current.clips[at] = Clip(line, slot, samples)
                // No text in the log: who was heard, who it is said to, and how early the line was ready.
                Log.d(TAG, "line ${line.startMs} heard=$heard listener=$listener voice=${voice.id} ready=${line.startMs - nowMs()}ms shift=${ear.shiftMs}")
                current.clips.keys.removeAll { index ->
                    val start = current.lines[index].startMs
                    start < now - KEEP_BEHIND_MS || start > now + AHEAD_MS * 2
                }
            }
        } catch (failure: Throwable) {
            Log.w(TAG, "voice stopped: ${failure.message}")
            if (!stopped) onActivity(ShontiDubActivity.FAILED)
            stopped = true
        } finally {
            synth?.close()
            prints?.close()
            sex?.close()
        }
    }

    private fun nextToPrepare(script: Script, now: Long): Int {
        for (at in script.firstAt(now) until script.lines.size) {
            val line = script.lines[at]
            if (line.startMs > now + AHEAD_MS) return -1
            if (script.clips.containsKey(at) || line.startMs < now + MIN_NOTICE_MS) continue
            // Its sound isn't downloaded yet: a later look will know who speaks.
            if (line.startMs > now + DECIDE_MS && !pitch.covers(line.startMs, line.endMs)) continue
            return at
        }
        return -1
    }

    private fun play() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var opened: AudioTrack? = null
        var duck = 1f
        var ducked: ((Float) -> Unit)? = null
        try {
            var track = createTrack().also { opened = it }
            val chunk = ShortArray(CHUNK)
            val mix = IntArray(CHUNK)
            val active = ArrayList<Playing>()
            val spoken = HashSet<Int>()
            var written = 0L
            var seenJumps = jumps
            var trackSpeed = 1f
            var running = false
            while (!stopped) {
                val current = script
                if (seenJumps != jumps) {
                    seenJumps = jumps
                    active.clear()
                    spoken.clear()
                    if (running) track.pause()
                    running = false
                    track.flush()
                    written = 0L
                }
                if (current == null || !playing) {
                    if (running) track.pause()
                    running = false
                    Thread.sleep(30)
                    continue
                }
                if (speed != trackSpeed) {
                    trackSpeed = speed
                    runCatching { track.playbackParams = track.playbackParams.setSpeed(trackSpeed) }
                }
                if (!running) {
                    track.play()
                    running = true
                }
                val waitingFrames = (written - (track.playbackHeadPosition.toLong() and 0xffffffffL)).coerceIn(0, 44_100)
                val at = nowMs() + (waitingFrames * 1_000 / ShontiDubSynth.SAMPLE_RATE * trackSpeed).toLong() + OUTPUT_DELAY_MS

                val first = current.firstAt(at - LATE_MS)
                var upcoming = Long.MAX_VALUE
                for (index in first until current.lines.size) {
                    val start = current.lines[index].startMs
                    val clip = current.clips[index]
                    if (index in spoken || clip == null) {
                        if (start > at + 1_000) break
                        continue
                    }
                    if (start > at) {
                        upcoming = start - at
                        break
                    }
                    if (at - start > LATE_MS) continue
                    if (active.any { it.leftMs > OVERLAP_MS }) break
                    spoken += index
                    if (clip.samples.isNotEmpty()) active += Playing(clip.samples)
                }

                mix.fill(0)
                for (clip in active) {
                    val count = minOf(CHUNK, clip.samples.size - clip.at)
                    for (i in 0 until count) mix[i] += clip.samples[clip.at + i].toInt()
                    clip.at += count
                }
                active.removeAll { it.at >= it.samples.size }
                for (i in 0 until CHUNK) chunk[i] = mix[i].coerceIn(-32_768, 32_767).toShort()
                val result = track.write(chunk, 0, CHUNK)
                if (result < 0) {
                    track.release()
                    opened = null
                    track = createTrack().also { opened = it }
                    running = false
                    written = 0L
                } else {
                    written += result
                }

                // Lower the film just before a line and keep it down through short pauses.
                val low = active.isNotEmpty() || upcoming < if (duck < 0.6f) 900L else 250L
                val target = if (low) DUCK else 1f
                if (duck != target) {
                    duck += (target - duck).coerceIn(-DUCK_STEP, DUCK_STEP)
                    val gain = duck
                    ducked = current.duck
                    main.post { current.duck(gain) }
                }
            }
        } catch (failure: Throwable) {
            Log.w(TAG, "audio stopped: ${failure.message}")
            if (!stopped) onActivity(ShontiDubActivity.FAILED)
            stopped = true
        } finally {
            opened?.release()
            ducked?.let { restore -> main.post { restore(1f) } }
        }
    }

    private fun createTrack(): AudioTrack {
        val format = AudioFormat.Builder()
            .setSampleRate(ShontiDubSynth.SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val smallest = AudioTrack.getMinBufferSize(
            ShontiDubSynth.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(smallest, CHUNK * 2 * 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { check(it.state == AudioTrack.STATE_INITIALIZED) { "No audio output" } }
    }

    private companion object {
        const val TAG = "ShontiDub"
        const val CHUNK = 882 // 20 ms
        const val DUCK = 0.18f
        const val DUCK_STEP = 0.08f
        const val JUMP_MS = 700L
        const val AHEAD_MS = 25_000L

        /** After a jump the sound arrives only a few seconds ahead; a line takes about a second to prepare. */
        const val DECIDE_MS = 5_000L
        const val LISTEN_MS = 75_000L
        const val MIN_NOTICE_MS = 400L
        const val KEEP_BEHIND_MS = 20_000L
        const val LATE_MS = 1_200L
        const val OVERLAP_MS = 60L
        const val OUTPUT_DELAY_MS = 40L
    }
}
