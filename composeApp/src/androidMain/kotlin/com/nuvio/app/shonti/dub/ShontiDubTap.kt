@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.shonti.dub

import androidx.media3.common.Format
import com.nuvio.app.features.audiosync.AudioSyncDecoder
import com.nuvio.app.features.audiosync.SileroVad
import com.nuvio.app.features.audiosync.SileroVadWeights
import com.nuvio.app.features.audiosync.SileroVadBundle
import com.nuvio.app.features.audiosync.SpeechAnalyzer
import com.nuvio.app.features.audiosync.SpeechTimeline

/**
 * Hears the film's audio as the player downloads it, about a minute ahead, to tell men from women before a line
 * is spoken. Uses the copy Audio Sync already makes; nothing is downloaded twice and no audio is kept.
 */
internal object ShontiDubTap {
    private class Run(val sourceKey: String, val pitch: ShontiDubPitch) {
        val decoder = SileroVadBundle.load().let { weights ->
            AudioSyncDecoder(PitchAnalyzer(weights, pitch), PitchAnalyzer(weights, pitch), allowVendorDecoders = false)
        }

        /** The first audio track met; other languages in the file are left alone. */
        @Volatile var track: Format? = null
    }

    private class PitchAnalyzer(weights: SileroVadWeights, private val pitch: ShontiDubPitch) :
        SpeechAnalyzer(SileroVad(weights), SpeechTimeline()) {
        override fun reset() = pitch.reset()
        override fun accept(samples: FloatArray, count: Int, sampleRate: Int, timeUs: Long) =
            pitch.accept(samples, count, sampleRate, timeUs)
    }

    @Volatile private var run: Run? = null

    @Synchronized
    fun start(sourceKey: String, pitch: ShontiDubPitch) {
        if (run?.sourceKey == sourceKey) return
        stop()
        pitch.clear()
        run = runCatching { Run(sourceKey, pitch) }.getOrNull()
    }

    @Synchronized
    fun stop() {
        run?.decoder?.release()
        run = null
    }

    fun wantsSamples(sourceKey: String, format: Format): Boolean {
        val current = run?.takeIf { it.sourceKey == sourceKey } ?: return false
        val track = current.track ?: format.also { current.track = it }
        return track.id == format.id && track.sampleMimeType == format.sampleMimeType && current.decoder.accepts(format)
    }

    fun onSample(sourceKey: String, format: Format, timeUs: Long, data: ByteArray, offset: Int, size: Int) {
        run?.takeIf { it.sourceKey == sourceKey }?.decoder?.offer(format, timeUs, data, offset, size)
    }

    fun onDiscontinuity(sourceKey: String) {
        run?.takeIf { it.sourceKey == sourceKey }?.decoder?.discontinuity()
    }

    /** The playing audio fills in what was downloaded before the dub was turned on. */
    fun wantsPlaybackPcm(timeUs: Long, durationUs: Long): Boolean {
        val current = run ?: return false
        return timeUs >= 0 && !current.pitch.covers(timeUs / 1_000, (timeUs + durationUs) / 1_000)
    }

    fun onPlaybackPcm(mono: FloatArray, frames: Int, sampleRate: Int, timeUs: Long) {
        if (!wantsPlaybackPcm(timeUs, frames * 1_000_000L / sampleRate)) return
        run?.decoder?.offerPlaybackPcm(mono, frames, sampleRate, timeUs)
    }
}
