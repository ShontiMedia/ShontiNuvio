package com.nuvio.tv.reshaped.livetv

import android.net.Uri
import android.util.SparseArray
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.PesReader
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.extractor.ts.TsPayloadReader
import com.nuvio.tv.reshaped.livetv.iptvts.LatmReader as LiveTvLatmReader

/*
 * Cable and satellite channels (DVB re-broadcasts, common in IPTV lists) send HE-AAC audio as
 * LATM/LOAS (stream type 0x11), usually with audioMuxVersion 1. Media3's LatmReader never gives
 * that audio a format, so the player waits for it forever and the channel loads endlessly with
 * no error. Live TV swaps in the fixed reader in iptvts/LatmReader.java (ported from ARVIO,
 * Apache-2.0); every other stream type and every non-Live-TV playback stays on Media3's own.
 */

/** [DefaultTsPayloadReaderFactory] with the fixed LATM reader for stream type 0x11. */
@OptIn(UnstableApi::class)
internal class LiveTvTsPayloadReaderFactory(
    private val flags: Int,
    private val delegate: TsPayloadReader.Factory = DefaultTsPayloadReaderFactory(flags),
) : TsPayloadReader.Factory {
    override fun createInitialPayloadReaders(): SparseArray<TsPayloadReader> =
        delegate.createInitialPayloadReaders()

    override fun createPayloadReader(streamType: Int, esInfo: TsPayloadReader.EsInfo): TsPayloadReader? {
        if (streamType != TsExtractor.TS_STREAM_TYPE_AAC_LATM) {
            return delegate.createPayloadReader(streamType, esInfo)
        }
        if (flags and DefaultTsPayloadReaderFactory.FLAG_IGNORE_AAC_STREAM != 0) return null
        return PesReader(LiveTvLatmReader(esInfo.language, esInfo.roleFlags, MimeTypes.VIDEO_MP2T))
    }
}

/**
 * [DefaultExtractorsFactory] whose MPEG-TS extractor uses [LiveTvTsPayloadReaderFactory] and a
 * continuous clock ([LiveTvContinuousClockExtractor]). Other containers come from the default factory unchanged.
 */
@OptIn(UnstableApi::class)
internal class LiveTvExtractorsFactory(
    private val tsFlags: Int,
    private val timestampSearchBytes: Int,
) : ExtractorsFactory {
    private val delegate = DefaultExtractorsFactory()
        .setTsExtractorFlags(tsFlags)
        .setTsExtractorTimestampSearchBytes(timestampSearchBytes)
    private var subtitleParserFactory: SubtitleParser.Factory = DefaultSubtitleParserFactory()
    private var textTrackTranscodingEnabled = true

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory {
        this.subtitleParserFactory = subtitleParserFactory
        delegate.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    @Deprecated("Deprecated in Java")
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory {
        this.textTrackTranscodingEnabled = textTrackTranscodingEnabled
        @Suppress("DEPRECATION")
        delegate.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
        return this
    }

    override fun createExtractors(): Array<Extractor> = replaceTs(delegate.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        replaceTs(delegate.createExtractors(uri, responseHeaders))

    private fun replaceTs(extractors: Array<Extractor>): Array<Extractor> =
        Array(extractors.size) { i -> if (extractors[i] is TsExtractor) newTsExtractor() else extractors[i] }

    private fun newTsExtractor(): Extractor = LiveTvContinuousClockExtractor(
        TsExtractor(
            TsExtractor.MODE_SINGLE_PMT,
            if (textTrackTranscodingEnabled) 0 else TsExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA,
            subtitleParserFactory,
            TimestampAdjuster(0),
            LiveTvTsPayloadReaderFactory(tsFlags),
            timestampSearchBytes,
        )
    )
}
