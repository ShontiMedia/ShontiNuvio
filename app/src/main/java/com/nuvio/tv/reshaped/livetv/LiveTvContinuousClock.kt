package com.nuvio.tv.reshaped.livetv

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.TrackOutput
import kotlin.math.abs

/*
 * A provider's archive is glued together from pieces, and a live channel's source can change behind the same
 * link. At that point the clock in the stream (PTS) jumps. HLS announces such a jump, a plain .ts over HTTP does
 * not: the player believes the times and freezes, or loses the sync between sound and picture. Here the times are
 * made continuous before the player sees them. Ported from Nuviofy's TempoContinuo.kt (jyan1992/nuviofy, GPL-3.0).
 */

/**
 * Turns the times of one stream into a continuous line. All tracks share the corrections, so sound and picture
 * stay together: around a jump the two are interleaved, and each sample takes the correction that puts it next to
 * what was just read.
 */
internal class LiveTvStreamClock {
    private val corrections = ArrayList<Long>().apply { add(0L) }
    private var furthestUs = C.TIME_UNSET

    fun reset() {
        corrections.clear()
        corrections.add(0L)
        furthestUs = C.TIME_UNSET
    }

    /** [leads]: only sound and picture may declare a jump, subtitles and data have long silences. */
    fun correct(timeUs: Long, leads: Boolean): Long {
        val reference = furthestUs
        if (reference == C.TIME_UNSET) {
            if (leads) furthestUs = timeUs
            return timeUs
        }
        for (i in corrections.indices.reversed()) {
            val corrected = timeUs - corrections[i]
            if (abs(corrected - reference) <= JUMP_US) {
                if (leads && corrected > reference) furthestUs = corrected
                return corrected
            }
        }
        if (!leads) return timeUs - corrections.last()
        val corrected = reference + SPLICE_US
        corrections.add(timeUs - corrected)
        if (corrections.size > MAX_CORRECTIONS) corrections.removeAt(0)
        furthestUs = corrected
        return corrected
    }

    private companion object {
        const val JUMP_US = 5_000_000L
        const val SPLICE_US = 40_000L
        const val MAX_CORRECTIONS = 4
    }
}

/** An MPEG-TS [Extractor] whose sample times go through a [LiveTvStreamClock]. */
@OptIn(UnstableApi::class)
internal class LiveTvContinuousClockExtractor(private val base: Extractor) : Extractor by base {
    private val clock = LiveTvStreamClock()

    override fun init(output: ExtractorOutput) = base.init(ContinuousOutput(output))

    override fun seek(position: Long, timeUs: Long) {
        clock.reset()
        base.seek(position, timeUs)
    }

    // Java default methods are not covered by "by base".
    override fun getSniffFailureDetails() = base.sniffFailureDetails

    override fun getUnderlyingImplementation(): Extractor = base.underlyingImplementation

    private inner class ContinuousOutput(private val output: ExtractorOutput) : ExtractorOutput by output {
        private val tracks = HashMap<Int, TrackOutput>()

        // The same id must give the same object, as the real output does.
        override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) {
            ContinuousTrack(output.track(id, type), leads = type == C.TRACK_TYPE_VIDEO || type == C.TRACK_TYPE_AUDIO)
        }
    }

    private inner class ContinuousTrack(
        private val track: TrackOutput,
        private val leads: Boolean,
    ) : TrackOutput by track {
        override fun durationUs(durationUs: Long) = track.durationUs(durationUs)

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) =
            track.sampleMetadata(clock.correct(timeUs, leads), flags, size, offset, cryptoData)
    }
}
