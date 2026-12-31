package com.nuvio.app.shonti.dub

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Listens to the film's own audio ahead of playback and keeps the voice pitch over time, so each line can be
 * read by a man's or a woman's voice. A pitch number per 32 ms is kept, and the sound itself for two minutes, in memory.
 */
internal class ShontiDubPitch {
    private val lock = SynchronizedObject()
    private val pitch = HashMap<Long, Float>()
    val sound = ShontiDubSound()
    private val frame = FloatArray(FRAME)
    private var filled = 0
    private var expectedUs = Long.MIN_VALUE
    private var frameStartUs = 0L
    private var sum = 0f
    private var summed = 0
    private var phase = 0.0

    fun reset() = synchronized(lock) {
        restart()
        sound.reset()
    }

    fun clear() = synchronized(lock) {
        restart()
        pitch.clear()
        sound.clear()
    }

    private fun restart() {
        filled = 0
        sum = 0f
        summed = 0
        phase = 0.0
        expectedUs = Long.MIN_VALUE
    }

    fun accept(mono: FloatArray, count: Int, rate: Int, timeUs: Long) = synchronized(lock) {
        if (count <= 0 || rate < RATE) return@synchronized
        sound.accept(mono, count, rate, timeUs)
        if (expectedUs != Long.MIN_VALUE && abs(timeUs - expectedUs) > 60_000L) restart()
        expectedUs = timeUs + count * 1_000_000L / rate
        val step = rate.toDouble() / RATE
        for (i in 0 until count) {
            // Averaging before dropping samples is filter enough for a pitch below 400 Hz.
            sum += mono[i]
            summed++
            phase += 1.0
            if (phase < step) continue
            phase -= step
            if (filled == 0) frameStartUs = timeUs + i * 1_000_000L / rate
            frame[filled++] = sum / summed
            sum = 0f
            summed = 0
            if (filled == FRAME) {
                val hz = detect(frame)
                pitch[(frameStartUs + FRAME * 500_000L / RATE) / BUCKET_US] = hz
                frame.copyInto(frame, 0, HOP, FRAME)
                filled = FRAME - HOP
                frameStartUs += HOP * 1_000_000L / RATE
            }
        }
    }

    /** True once the audio between the two times was heard. */
    fun covers(startMs: Long, endMs: Long): Boolean = synchronized(lock) {
        val from = startMs * 1_000 / BUCKET_US
        val to = maxOf(from, endMs * 1_000 / BUCKET_US)
        (from..to).count { it in pitch } * 10 >= (to - from + 1) * 8
    }

    /** The pitch of every frame with a clear voice between the two times. */
    fun voiced(startMs: Long, endMs: Long): List<Float> = synchronized(lock) {
        (startMs * 1_000 / BUCKET_US..endMs * 1_000 / BUCKET_US).mapNotNull { bucket -> pitch[bucket]?.takeIf { it > 0f } }
    }

    /**
     * How far the voices are from the subtitle, in ms: negative when a line is shown after it is said. 0 when
     * [lines] fit as they are, or it isn't clear. A subtitle a third of a second off gives many lines the
     * voice of the person before or after.
     */
    fun shift(lines: List<ShontiDubLine>): Long = synchronized(lock) {
        val heard = lines.filter { covers(it.startMs - 1_500, it.endMs + 1_500) }
        if (heard.size < 20) return@synchronized 0L
        val fits = (-SHIFT_STEPS..SHIFT_STEPS).map { fit(heard, it * SHIFT_MS) }
        val best = fits.max()
        if (best - fits[SHIFT_STEPS] < 0.08f) return@synchronized 0L
        // The middle of all that are nearly as good.
        val near = fits.indices.filter { fits[it] > best - 0.01f }
        (near.average() - SHIFT_STEPS).roundToInt() * SHIFT_MS
    }

    /** How well "a voice is heard" agrees with "a line is shown", from -1 to 1, in and right around the lines. */
    private fun fit(lines: List<ShontiDubLine>, shiftMs: Long): Float {
        val shown = HashMap<Long, Boolean>()
        for (line in lines) {
            val from = (line.startMs + shiftMs) * 1_000 / BUCKET_US
            val to = (line.endMs + shiftMs) * 1_000 / BUCKET_US
            for (bucket in from - AROUND..to + AROUND) {
                if (bucket in from..to) shown[bucket] = true else if (bucket !in shown) shown[bucket] = false
            }
        }
        var both = 0f
        var shownOnly = 0f
        var voicedOnly = 0f
        var neither = 0f
        for ((bucket, inLine) in shown) {
            val voiced = (pitch[bucket] ?: continue) > 0f
            if (inLine) { if (voiced) both++ else shownOnly++ } else { if (voiced) voicedOnly++ else neither++ }
        }
        val spread = (both + shownOnly) * (voicedOnly + neither) * (both + voicedOnly) * (shownOnly + neither)
        return if (spread <= 0f) 0f else (both * neither - shownOnly * voicedOnly) / sqrt(spread)
    }

    fun gender(startMs: Long, endMs: Long): ShontiDubGender = synchronized(lock) {
        val voiced = voiced(startMs, endMs)
        if (voiced.size < MIN_VOICED) return@synchronized ShontiDubGender.UNKNOWN
        // Not the middle value: a man's low voice is heard clearly in fewer frames, and the edges of his line
        // often hold the woman he talks to. Low frames are rare in a woman's line, so a third of them is enough.
        val low = voiced.count { it < MAN_BELOW_HZ }
        val high = voiced.count { it > WOMAN_ABOVE_HZ }
        when {
            low * 3 >= voiced.size -> ShontiDubGender.MAN
            high * 2 > voiced.size -> ShontiDubGender.WOMAN
            else -> ShontiDubGender.UNKNOWN
        }
    }

    /** The voice pitch of one 64 ms frame, or 0 when there is no clear voice. */
    private fun detect(x: FloatArray): Float {
        val window = FRAME - MAX_LAG
        var energy = 0f
        for (i in 0 until window) energy += x[i] * x[i]
        if (sqrt(energy / window) < 0.002f) return 0f
        val scores = FloatArray(MAX_LAG + 1)
        var best = 0f
        for (lag in MIN_LAG..MAX_LAG) {
            var cross = 0f
            var other = 0f
            for (i in 0 until window) {
                cross += x[i] * x[i + lag]
                other += x[i + lag] * x[i + lag]
            }
            val score = cross / sqrt(energy * other + 1e-9f)
            scores[lag] = score
            if (score > best) best = score
        }
        // Low on purpose: a man behind music or in an old film scores less than a woman does.
        if (best < 0.45f) return 0f
        // The first strong peak, or a man's voice reads an octave low.
        for (lag in MIN_LAG + 1 until MAX_LAG) {
            if (scores[lag] >= best * 0.88f && scores[lag] >= scores[lag - 1] && scores[lag] >= scores[lag + 1]) {
                return RATE.toFloat() / lag
            }
        }
        return 0f
    }

    companion object {
        private const val RATE = 8_000
        private const val FRAME = 512
        private const val HOP = 256
        private const val BUCKET_US = 32_000L
        private const val MIN_LAG = 20 // 400 Hz
        private const val MAX_LAG = 115 // 70 Hz
        private const val MIN_VOICED = 5
        private const val SHIFT_MS = 100L
        private const val SHIFT_STEPS = 8
        private const val AROUND = 47L // 1.5 s
        private const val MAN_BELOW_HZ = 158f
        private const val WOMAN_ABOVE_HZ = 172f

        /**
         * Who a line is said to, from who speaks around it: in a talk between a man and a woman it is the other
         * one. Unknown when only one kind of voice is near; then the model reads the text on its own.
         */
        fun listener(lines: List<ShontiDubLine>, genders: List<ShontiDubGender>, at: Int): ShontiDubGender {
            val speaker = genders[at]
            if (speaker == ShontiDubGender.UNKNOWN) return ShontiDubGender.UNKNOWN
            var before = at - 1
            var after = at + 1
            repeat(3) {
                val previous = genders.getOrNull(before)
                    ?.takeIf { lines[at].startMs - lines[before].endMs < NEAR_MS }
                val next = genders.getOrNull(after)
                    ?.takeIf { lines[after].startMs - lines[at].endMs < NEAR_MS }
                for (other in listOf(previous, next)) {
                    if (other != null && other != ShontiDubGender.UNKNOWN && other != speaker) return other
                }
                before--
                after++
            }
            return ShontiDubGender.UNKNOWN
        }

        /**
         * The voice for the line at [at]: the one that was heard, or a guess for a line too short to tell. An answer
         * in the same subtitle is the other person, when both kinds of voice are near; anything else goes on as before.
         */
        fun speaker(
            lines: List<ShontiDubLine>,
            genders: List<ShontiDubGender>,
            at: Int,
            last: ShontiDubGender,
        ): ShontiDubGender {
            if (genders[at] != ShontiDubGender.UNKNOWN) return genders[at]
            val mixed = ShontiDubGender.MAN in genders && ShontiDubGender.WOMAN in genders
            if (!lines[at].answers || !mixed) return last
            return when (last) {
                ShontiDubGender.MAN -> ShontiDubGender.WOMAN
                ShontiDubGender.WOMAN -> ShontiDubGender.MAN
                ShontiDubGender.UNKNOWN -> last
            }
        }

        private const val NEAR_MS = 6_000L
    }
}
