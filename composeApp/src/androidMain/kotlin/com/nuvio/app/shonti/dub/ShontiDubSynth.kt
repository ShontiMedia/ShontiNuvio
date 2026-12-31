package com.nuvio.app.shonti.dub

import java.io.Closeable
import java.io.File
import java.text.Normalizer
import java.util.Random
import kotlin.math.abs

/** Reads Hebrew text aloud with RenikudPlus (pronunciation) and BlueV3 (voice), both on the phone. */
internal class ShontiDubSynth(private val directory: File) : Closeable {
    class Speech(val samples: ShortArray, val ipa: String)

    private val open = ArrayList<ShontiDubSession>()
    private fun load(name: String) = ShontiDubSession(File(directory, name), THREADS).also { open += it }

    private val pronunciation: ShontiDubSession
    private val duration: ShontiDubSession
    private val text: ShontiDubSession
    private val flow: ShontiDubSession
    private val vocoder: ShontiDubSession
    private val g2p: ShontiDubG2p
    private val styles = HashMap<ShontiDubVoice, ShontiDubStyle>()

    init {
        try {
            pronunciation = load(ShontiDubModels.PRONUNCIATION)
            duration = load(ShontiDubModels.DURATION)
            text = load(ShontiDubModels.TEXT)
            flow = load(ShontiDubModels.FLOW)
            vocoder = load(ShontiDubModels.VOCODER)
            g2p = ShontiDubG2p(pronunciation::metadata)
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    private fun style(voice: ShontiDubVoice) = styles.getOrPut(voice) {
        ShontiDubStyle.parse(File(directory, ShontiDubModels.voiceFile(voice)).readText())
    }

    fun pronounce(line: String, speaker: ShontiDubGender, listener: ShontiDubGender): String {
        val input = g2p.encode(Normalizer.normalize(line, Normalizer.Form.NFD))
        val length = input.ids.size.toLong()
        val (consonants, vowels, stress) = pronunciation.run(
            arrayOf("consonant_logits", "vowel_logits", "stress_logits"),
            ShontiDubSession.Tensor("input_ids", input.ids, 1, length),
            ShontiDubSession.Tensor("attention_mask", LongArray(input.ids.size) { 1L }, 1, length),
            ShontiDubSession.Tensor("speaker", longArrayOf(speaker.modelId), 1),
            ShontiDubSession.Tensor("target_speaker", longArrayOf(listener.modelId), 1),
        )
        return g2p.decode(input, consonants, vowels, stress)
    }

    /** Speaks [ipa], faster (up to [MAX_SPEED]) when it would not fit in [slotSeconds]. 44.1 kHz mono. */
    fun speak(ipa: String, voice: ShontiDubVoice, slotSeconds: Float): ShortArray {
        val style = style(voice)
        val ids = ShontiDubTokens.encode(ipa)
        val length = ids.size.toLong()
        val idsInput = ShontiDubSession.Tensor("text_ids", ids, 1, length)
        val textMask = ShontiDubSession.Tensor("text_mask", FloatArray(ids.size) { 1f }, 1, 1, length)
        val speech = ShontiDubSession.Tensor("style_ttl", style.speech, 1, 50, 256)
        val natural = duration.run(
            arrayOf("duration"),
            idsInput,
            ShontiDubSession.Tensor("style_dp", style.duration, 1, 8, 16),
            textMask,
        )[0][0] / style.pace
        val speed = (natural / slotSeconds.coerceAtLeast(0.3f)).coerceIn(1f, MAX_SPEED)
        val seconds = (natural / speed).coerceIn(0.2f, MAX_SECONDS)
        val embedded = ShontiDubSession.Tensor(
            "text_emb", text.run(arrayOf("text_emb"), idsInput, speech, textMask)[0], 1, 256, length,
        )
        val frames = ((seconds * SAMPLE_RATE).toInt() + FRAME - 1) / FRAME
        val random = Random(SEED)
        var latent = FloatArray(CHANNELS * frames) { random.nextGaussian().toFloat() }
        val latentMask = ShontiDubSession.Tensor("latent_mask", FloatArray(frames) { 1f }, 1, 1, frames.toLong())
        val total = ShontiDubSession.Tensor("total_step", floatArrayOf(STEPS.toFloat()), 1)
        val guidance = ShontiDubSession.Tensor("cfg_scale", floatArrayOf(4f), 1)
        for (step in 0 until STEPS) {
            latent = flow.run(
                arrayOf("denoised_latent"),
                ShontiDubSession.Tensor("noisy_latent", latent, 1, CHANNELS.toLong(), frames.toLong()),
                embedded,
                speech,
                latentMask,
                textMask,
                ShontiDubSession.Tensor("current_step", floatArrayOf(step.toFloat()), 1),
                total,
                guidance,
            )[0]
        }
        val wave = vocoder.run(
            arrayOf("waveform"),
            ShontiDubSession.Tensor("latent", latent, 1, CHANNELS.toLong(), frames.toLong()),
        )[0]
        return trimmed(wave)
    }

    /** Cuts the silence around the speech and keeps the peak below clipping. */
    private fun trimmed(wave: FloatArray): ShortArray {
        val first = wave.indexOfFirst { abs(it) > 0.01f }
        if (first < 0) return ShortArray(0)
        val last = wave.indexOfLast { abs(it) > 0.01f }
        val from = (first - SAMPLE_RATE / 50).coerceAtLeast(0)
        val to = (last + SAMPLE_RATE * 6 / 100).coerceAtMost(wave.size)
        val peak = wave.maxOf { abs(it) }
        val gain = if (peak > 0.95f) 0.95f / peak else 1f
        return ShortArray(to - from) { (wave[from + it] * gain * 32_767f).toInt().toShort() }
    }

    override fun close() {
        open.forEach { it.close() }
        open.clear()
    }

    companion object {
        const val SAMPLE_RATE = 44_100
        const val MAX_SPEED = 1.4f
        private const val MAX_SECONDS = 20f
        private const val FRAME = 3_072
        private const val CHANNELS = 144
        private const val STEPS = 8
        private const val SEED = 7L
        private const val THREADS = 3
    }
}
