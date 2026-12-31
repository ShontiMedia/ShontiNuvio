package com.nuvio.app.shonti.dub

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The film's sound around the next lines, 16 kHz, in memory only and for two minutes at most: long enough to take
 * a voice print of each line before it is spoken.
 */
internal class ShontiDubSound {
    private val lock = SynchronizedObject()
    private val blocks = LinkedHashMap<Long, ShortArray>()
    private var expectedUs = Long.MIN_VALUE
    private var at = 0L
    private var sum = 0f
    private var summed = 0
    private var phase = 0.0

    fun clear() = synchronized(lock) {
        blocks.clear()
        restart()
    }

    fun reset() = synchronized(lock) { restart() }

    private fun restart() {
        expectedUs = Long.MIN_VALUE
        sum = 0f
        summed = 0
        phase = 0.0
    }

    fun accept(mono: FloatArray, count: Int, rate: Int, timeUs: Long) = synchronized(lock) {
        if (count <= 0 || rate < RATE || timeUs < 0) return@synchronized
        if (expectedUs == Long.MIN_VALUE || abs(timeUs - expectedUs) > 60_000L) {
            restart()
            at = timeUs * RATE / 1_000_000L
        }
        expectedUs = timeUs + count * 1_000_000L / rate
        val step = rate.toDouble() / RATE
        for (i in 0 until count) {
            sum += mono[i]
            summed++
            phase += 1.0
            if (phase < step) continue
            phase -= step
            val block = blocks.getOrPut(at / BLOCK) { ShortArray(BLOCK) }
            block[(at % BLOCK).toInt()] = (sum / summed * 32_767f).coerceIn(-32_768f, 32_767f).toInt().toShort()
            at++
            sum = 0f
            summed = 0
        }
        while (blocks.size > MAX_BLOCKS) blocks.remove(blocks.keys.first())
    }

    /** The sound between two times, or null when part of it was not heard or is gone. */
    fun read(startMs: Long, endMs: Long): FloatArray? = synchronized(lock) {
        val from = startMs.coerceAtLeast(0) * RATE / 1_000
        val result = FloatArray(((endMs * RATE / 1_000) - from).coerceAtLeast(0).toInt())
        for (i in result.indices) {
            val position = from + i
            val block = blocks[position / BLOCK] ?: return@synchronized null
            result[i] = block[(position % BLOCK).toInt()] / 32_768f
        }
        result
    }

    companion object {
        const val RATE = 16_000
        private const val BLOCK = 1_600
        private const val MAX_BLOCKS = 1_200
    }
}

/** The 80 mel bands per 10 ms that the voice print model reads (Kaldi's filter bank, average removed). */
internal object ShontiDubMel {
    const val BANDS = 80
    private const val WINDOW = 400
    private const val HOP = 160
    private const val FFT = 512
    private val window = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1))).pow(0.85).toFloat() }
    private val cosines = FloatArray(FFT / 2) { cos(2 * PI * it / FFT).toFloat() }
    private val sines = FloatArray(FFT / 2) { -sin(2 * PI * it / FFT).toFloat() }
    private val bands: List<Pair<Int, FloatArray>> = run {
        fun mel(hz: Double) = 1127.0 * ln(1.0 + hz / 700.0)
        val low = mel(20.0)
        val width = (mel(ShontiDubSound.RATE / 2.0) - low) / (BANDS + 1)
        List(BANDS) { band ->
            val left = low + band * width
            val weights = FloatArray(FFT / 2) { bin ->
                val at = mel(bin * ShontiDubSound.RATE.toDouble() / FFT)
                val up = (at - left) / width
                val down = (left + 2 * width - at) / width
                max(0.0, minOf(up, down)).toFloat()
            }
            val first = weights.indexOfFirst { it > 0f }.coerceAtLeast(0)
            first to weights.copyOfRange(first, weights.indexOfLast { it > 0f }.coerceAtLeast(first) + 1)
        }
    }

    fun frames(samples: Int): Int = if (samples < WINDOW) 0 else 1 + (samples - WINDOW) / HOP

    fun features(sound: FloatArray): FloatArray {
        val count = frames(sound.size)
        val result = FloatArray(count * BANDS)
        val real = FloatArray(FFT)
        val imaginary = FloatArray(FFT)
        for (frame in 0 until count) {
            val start = frame * HOP
            var mean = 0f
            for (i in 0 until WINDOW) mean += sound[start + i]
            mean /= WINDOW
            real.fill(0f)
            imaginary.fill(0f)
            for (i in 0 until WINDOW) {
                val here = sound[start + i] - mean
                val before = if (i == 0) here else sound[start + i - 1] - mean
                real[i] = (here - 0.97f * before) * window[i]
            }
            transform(real, imaginary)
            for ((band, filter) in bands.withIndex()) {
                var energy = 0f
                for ((i, weight) in filter.second.withIndex()) {
                    val bin = filter.first + i
                    energy += weight * (real[bin] * real[bin] + imaginary[bin] * imaginary[bin])
                }
                result[frame * BANDS + band] = ln(max(energy, 1.1920929e-7f))
            }
        }
        for (band in 0 until BANDS) {
            var mean = 0f
            for (frame in 0 until count) mean += result[frame * BANDS + band]
            mean /= max(count, 1)
            for (frame in 0 until count) result[frame * BANDS + band] -= mean
        }
        return result
    }

    private fun transform(real: FloatArray, imaginary: FloatArray) {
        var j = 0
        for (i in 1 until FFT) {
            var bit = FFT shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val r = real[i]; real[i] = real[j]; real[j] = r
                val m = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = m
            }
        }
        var size = 2
        while (size <= FFT) {
            val half = size / 2
            val stride = FFT / size
            for (start in 0 until FFT step size) {
                for (k in 0 until half) {
                    val c = cosines[k * stride]
                    val s = sines[k * stride]
                    val a = start + k
                    val b = a + half
                    val r = real[b] * c - imaginary[b] * s
                    val m = real[b] * s + imaginary[b] * c
                    real[b] = real[a] - r
                    imaginary[b] = imaginary[a] - m
                    real[a] += r
                    imaginary[a] += m
                }
            }
            size *= 2
        }
    }
}

/**
 * Decides man or woman for each line. One line alone is often too short, noisy or low to tell, so every line also
 * counts the lines that sound like the same person, as far as the film was heard.
 */
internal class ShontiDubEar(
    private val pitch: ShontiDubPitch,
    /** Turns mel features (frames x 80) into a voice print, or null when there is no such model. */
    private val print: ((FloatArray, Int) -> FloatArray)?,
    /** The same features to how much the voice is a woman's: above 0 a woman, below 0 a man. Pitch alone when null. */
    private val sex: ((FloatArray, Int) -> Float)? = null,
) {
    private class Heard(val score: Float, val print: FloatArray?)

    private val heard = HashMap<Long, Heard>()
    private var checked = 0
    private val cast = ShontiDubCast()
    private var castSize = 0

    /** How far the voices are from the subtitle's times; see [ShontiDubPitch.shift]. */
    var shiftMs = 0L
        private set

    /** Looks again whether the subtitle is early or late, now and then until enough lines were heard. */
    fun align(lines: List<ShontiDubLine>) {
        if (heard.size < checked + 12 || checked >= 80) return
        checked = heard.size
        val known = lines.filter { it.startMs in heard }
        val shift = pitch.shift(known)
        if (abs(shift - shiftMs) < 150) return
        shiftMs = shift
        // Lines whose sound is still kept are heard again in the right place.
        for (line in known) {
            if (pitch.sound.read(line.startMs + shift, line.endMs + shift) == null) continue
            val before = heard.remove(line.startMs) ?: continue
            if (!listen(line)) heard[line.startMs] = before
        }
    }

    /** True when [line] was heard now, false when it was known already or its sound isn't here yet. */
    fun listen(line: ShontiDubLine): Boolean {
        val from = line.startMs + shiftMs
        val to = line.endMs + shiftMs
        if (line.startMs in heard || !pitch.covers(from, to)) return false
        val sound = pitch.sound.read(from, minOf(to, from + MAX_MS))
        val features = if (sound == null || sound.size < MIN_SAMPLES) null else ShontiDubMel.features(sound)
        val frames = ShontiDubMel.frames(sound?.size ?: 0)
        val vector = if (print == null || features == null) null else {
            print.invoke(features, frames).also { vector ->
                var length = 0f
                for (value in vector) length += value * value
                length = sqrt(length).coerceAtLeast(1e-6f)
                for (i in vector.indices) vector[i] /= length
            }
        }
        // A young man in a comedy talks as high as a woman, so the pitch only tells that somebody speaks.
        val tone = score(pitch.voiced(from, to))
        val sounds = if (sex == null || features == null || tone == 0f) tone else (sex.invoke(features, frames) / 2).coerceIn(-3f, 3f)
        // "אני שמחה" is said by a woman, however low her voice is.
        heard[line.startMs] = Heard(
            when (ShontiDubText.saidBy(line.text)) {
                ShontiDubGender.WOMAN -> (sounds + 3f) / 2 + 0.01f
                ShontiDubGender.MAN -> (sounds - 3f) / 2 - 0.01f
                ShontiDubGender.UNKNOWN -> sounds
            },
            vector,
        )
        return true
    }

    fun gender(line: ShontiDubLine): ShontiDubGender {
        val said = ShontiDubText.saidBy(line.text)
        if (said != ShontiDubGender.UNKNOWN) return said
        val own = heard[line.startMs] ?: return pitch.gender(line.startMs + shiftMs, line.endMs + shiftMs)
        var total = own.score
        var weight = if (own.score == 0f) 0f else 1f
        own.print?.let { mine ->
            val alike = ArrayList<Pair<Float, Float>>()
            for (other in heard.values) {
                if (other === own || other.score == 0f) continue
                val print = other.print ?: continue
                var likeness = 0f
                for (i in mine.indices) likeness += mine[i] * print[i]
                if (likeness > ALIKE) alike += (likeness - ALIKE) to other.score
            }
            alike.sortByDescending { it.first }
            for ((likeness, score) in alike.take(40)) {
                total += 5f * likeness * score
                weight += 5f * likeness
            }
        }
        return when {
            weight == 0f -> ShontiDubGender.UNKNOWN
            total / weight > (if (sex == null) WOMAN_ABOVE else 0f) -> ShontiDubGender.WOMAN
            else -> ShontiDubGender.MAN
        }
    }

    /** The dub voice of the character who says [line], the same one through the film. */
    fun voice(line: ShontiDubLine, lines: List<ShontiDubLine>, speaker: ShontiDubGender, chosen: ShontiDubVoice): ShontiDubVoice {
        if (heard.size >= castSize + 3 || heard.size < castSize) {
            castSize = heard.size
            // Around this line, not the whole film: what was settled earlier is remembered.
            val near = lines.filter { it.startMs > line.startMs - CAST_MS && it.startMs in heard }
            cast.update(
                near.mapNotNull { other ->
                    val sound = heard.getValue(other.startMs)
                    val print = sound.print ?: return@mapNotNull null
                    if (sound.score == 0f) null else ShontiDubCast.Heard(other.startMs, gender(other), other.endMs - other.startMs, print)
                },
            )
        }
        return cast.voice(line.startMs, speaker, heard[line.startMs]?.print, chosen)
    }

    companion object {
        private const val CAST_MS = 600_000L
        private const val MAX_MS = 3_000L
        private const val MIN_SAMPLES = 6_400
        private const val ALIKE = 0.25f

        /**
         * Below the middle on purpose: over several lines a woman with a low voice still comes out near 0,
         * and nearly every man far below it.
         */
        private const val WOMAN_ABOVE = -0.7f

        /** Above 0 a woman, below 0 a man. Fitted on 97 readers (LibriSpeech), clean and under film sound. */
        internal fun score(voiced: List<Float>): Float {
            if (voiced.size < 5) return 0f
            val size = voiced.size.toFloat()
            val logs = voiced.map { log2(it / 160f) }.sorted()
            val middle = if (logs.size % 2 == 1) logs[logs.size / 2] else (logs[logs.size / 2 - 1] + logs[logs.size / 2]) / 2
            val total = 1.409f - 7.235f * (voiced.count { it < 140f } / size) - 2.853f * (voiced.count { it < 158f } / size) +
                2.114f * (voiced.count { it > 172f } / size) + 0.693f * (voiced.count { it > 200f } / size) +
                0.519f * middle - 2.027f * logs.average().toFloat()
            return total.coerceIn(-3f, 3f)
        }
    }
}
