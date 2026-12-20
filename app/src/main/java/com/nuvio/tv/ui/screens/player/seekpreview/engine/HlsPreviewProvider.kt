@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player.seekpreview.engine

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import com.nuvio.tv.ui.screens.player.HlsParameterSetInitDataSource
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import com.nuvio.tv.ui.screens.player.seekpreview.local.KeyframeSink
import com.nuvio.tv.ui.screens.player.seekpreview.local.KeyframeThumbnailDecoder
import com.nuvio.tv.ui.screens.player.seekpreview.local.VideoTapTrackOutput
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.math.BigInteger
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pictures for an on-demand HLS stream, which has no single file for the keyframe engine to read:
 * the first keyframe of the segment under the asked position, taken from the smallest quality.
 * Only the start of a segment is downloaded, up to the end of that keyframe.
 */
internal class HlsPreviewProvider(
    context: Context,
    private val url: String,
    headers: Map<String, String>,
) : PreviewPictureProvider {
    private class Keyframe(val format: Format, val bytes: ByteArray)

    private val dataSources: DataSource.Factory = HlsParameterSetInitDataSource.Factory(
        DefaultDataSource.Factory(context, PlayerPlaybackNetworking.createHttpDataSourceFactory(headers)),
    )
    private val decoder = KeyframeThumbnailDecoder(THUMB_WIDTH)
    private var playlist: HlsMediaPlaylist? = null
    private val startsUs by lazy(LazyThreadSafetyMode.NONE) { playlist!!.segments.map { it.relativeStartTimeUs }.toLongArray() }
    private val keys = HashMap<String, ByteArray>()
    private val inits = HashMap<String, ByteArray>()

    private val workLock = Any()
    private var worker: Thread? = null
    @Volatile private var closed = false

    override fun picture(positionMs: Long): ServerPreviewProvider.Picture? {
        synchronized(workLock) {
            if (closed) throw IOException("HLS previews closed")
            worker = Thread.currentThread()
        }
        try {
            val media = playlist ?: loadPlaylist().also { playlist = it }
            val index = hlsSegmentIndex(startsUs, positionMs * 1_000L)
            if (index < 0) return null
            val segment = media.segments[index]
            if (segment.hasGapTag || segment.drmInitData != null) return null
            val keyframe = readKeyframe(media, segment) ?: return null
            val frame = decode(keyframe, segment.relativeStartTimeUs) ?: return null
            val bitmap = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size) ?: return null
            val startMs = segment.relativeStartTimeUs / 1_000L
            val endMs = (segment.relativeStartTimeUs + segment.durationUs) / 1_000L
            return ServerPreviewProvider.Picture(bitmap, startMs, maxOf(endMs, startMs + 1))
        } finally {
            // An interrupt from cancel() must not leak into the pool thread's next job.
            synchronized(workLock) { worker = null; Thread.interrupted() }
        }
    }

    private fun loadPlaylist(): HlsMediaPlaylist {
        val first = load(HlsPlaylistParser(), Uri.parse(url))
        val media = if (first is HlsMultivariantPlaylist) {
            val variant = first.variants.getOrNull(hlsPreviewVariant(first.variants.map {
                HlsVariantInfo(it.format.height, it.format.bitrate, it.format.codecs)
            })) ?: throw IOException("no HLS video variant")
            load(HlsPlaylistParser(first, null), variant.url)
        } else first
        if (media !is HlsMediaPlaylist || !media.hasEndTag || media.segments.isEmpty()) throw IOException("not an on-demand HLS playlist")
        return media
    }

    private fun load(parser: HlsPlaylistParser, uri: Uri): HlsPlaylist =
        ParsingLoadable.load(dataSources.createDataSource(), parser, uri, C.DATA_TYPE_MANIFEST)

    private fun readKeyframe(media: HlsMediaPlaylist, segment: HlsMediaPlaylist.Segment): Keyframe? {
        val init = segment.initializationSegment?.let { part ->
            inits.getOrPut("${part.url}|${part.byteRangeOffset}") { open(media, part).use { it.readCapped(MAX_INIT_BYTES) } }
        }
        return open(media, segment).use { body ->
            val input = if (init != null) SequenceInputStream(ByteArrayInputStream(init), body) else body
            firstKeyframe(if (init != null) mp4Extractor() else tsExtractor(), input)
        }
    }

    private fun open(media: HlsMediaPlaylist, part: HlsMediaPlaylist.SegmentBase): InputStream {
        val spec = DataSpec.Builder().setUri(UriUtil.resolveToUri(media.baseUri, part.url))
            .setPosition(part.byteRangeOffset).setLength(part.byteRangeLength).build()
        val raw = DataSourceInputStream(dataSources.createDataSource(), spec)
        val keyUri = part.fullSegmentEncryptionKeyUri ?: return raw
        val iv = part.encryptionIV ?: return raw
        try {
            val key = keys.getOrPut(keyUri) {
                DataSourceInputStream(dataSources.createDataSource(), DataSpec(UriUtil.resolveToUri(media.baseUri, keyUri)))
                    .use { it.readCapped(MAX_KEY_BYTES) }
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS7Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(hlsIv(iv)))
            return CipherInputStream(raw, cipher)
        } catch (error: Exception) {
            raw.close()
            throw if (error is IOException) error else IOException("HLS key unusable", error)
        }
    }

    private fun tsExtractor() = TsExtractor(
        TsExtractor.MODE_HLS, TsExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA, SubtitleParser.Factory.UNSUPPORTED, TimestampAdjuster(0),
        DefaultTsPayloadReaderFactory(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES),
        TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES,
    )

    private fun mp4Extractor() = FragmentedMp4Extractor(
        SubtitleParser.Factory.UNSUPPORTED, FragmentedMp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA,
    )

    private fun firstKeyframe(extractor: Extractor, stream: InputStream): Keyframe? {
        var found: Keyframe? = null
        val sink = object : KeyframeSink {
            override fun wantsKeyframes() = found == null
            override fun wantsKeyframe(timeUs: Long) = found == null
            override fun onKeyframe(format: Format, timeUs: Long, data: ByteArray, offset: Int, size: Int) {
                if (found == null) found = Keyframe(format, data.copyOfRange(offset, offset + size))
            }
        }
        val input = DefaultExtractorInput(DataReader { buffer, offset, length -> stream.read(buffer, offset, length) }, 0, C.LENGTH_UNSET.toLong())
        val tracks = HashMap<Int, TrackOutput>()
        extractor.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int) = tracks.getOrPut(id) {
                if (type == C.TRACK_TYPE_VIDEO) VideoTapTrackOutput(DiscardingTrackOutput(), sink) else DiscardingTrackOutput()
            }
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) = Unit
        })
        try {
            val seek = PositionHolder()
            while (found == null && input.position < MAX_SEGMENT_BYTES) {
                if (closed || Thread.currentThread().isInterrupted) throw IOException("HLS preview cancelled")
                if (extractor.read(input, seek) != Extractor.RESULT_CONTINUE) break
            }
        } finally { extractor.release() }
        return found
    }

    private fun decode(keyframe: Keyframe, timeUs: Long): KeyframeThumbnailDecoder.Frame? {
        val format = MediaFormatUtil.createMediaFormatFromFormat(keyframe.format).apply {
            keyframe.format.codecs?.let { setString("reshaped-codecs", it) }
        }
        repeat(DECODE_ATTEMPTS) {
            val done = PreviewDecodeGate.tryRun(foreground = true) {
                listOf(decoder.decode(format, keyframe.bytes, 0, keyframe.bytes.size, timeUs))
            }
            if (done != null) return done.first()
            Thread.sleep(50)
        }
        throw IOException("preview decoder busy")
    }

    private fun InputStream.readCapped(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8 * 1024)
        while (true) {
            val count = read(chunk)
            if (count < 0) return out.toByteArray()
            if (out.size() + count > limit) throw IOException("HLS part above limit")
            out.write(chunk, 0, count)
        }
    }

    override fun cancel() { synchronized(workLock) { worker?.interrupt() } }

    override fun close() {
        closed = true
        cancel()
        // Releasing waits for a decode in progress, and close() can run on the main thread.
        Thread({ decoder.release() }, "NuvioHlsPreviewClose").apply { isDaemon = true }.start()
    }

    private companion object {
        const val THUMB_WIDTH = 320
        const val DECODE_ATTEMPTS = 20
        const val MAX_KEY_BYTES = 1024
        const val MAX_INIT_BYTES = 1024 * 1024
        const val MAX_SEGMENT_BYTES = 8L * 1024 * 1024
    }
}

internal data class HlsVariantInfo(val height: Int, val bitrate: Int, val codecs: String?)

/** The cheapest variant with a picture at least [MIN_VARIANT_HEIGHT] lines high, else the cheapest; -1 without video. */
internal fun hlsPreviewVariant(variants: List<HlsVariantInfo>): Int {
    val video = variants.withIndex().filter { (_, variant) ->
        variant.height > 0 || variant.codecs == null || VIDEO_CODECS.any { it in variant.codecs.lowercase() }
    }
    val large = video.filter { it.value.height >= MIN_VARIANT_HEIGHT }
    return (large.ifEmpty { video }).minByOrNull { it.value.bitrate.takeIf { rate -> rate > 0 } ?: Int.MAX_VALUE }?.index ?: -1
}

/** Index of the segment playing at [positionUs], given the segments' start times in order. */
internal fun hlsSegmentIndex(startsUs: LongArray, positionUs: Long): Int {
    if (startsUs.isEmpty()) return -1
    val found = startsUs.binarySearch(positionUs)
    return if (found >= 0) found else (-found - 2).coerceAtLeast(0)
}

/** A playlist's hexadecimal IV (or media sequence number) as the 16 bytes AES needs. */
internal fun hlsIv(value: String): ByteArray {
    val digits = if (value.startsWith("0x", ignoreCase = true)) value.substring(2) else value
    val bytes = BigInteger(digits, 16).toByteArray()
    val iv = ByteArray(16)
    val count = minOf(bytes.size, iv.size)
    bytes.copyInto(iv, iv.size - count, bytes.size - count, bytes.size)
    return iv
}

private const val MIN_VARIANT_HEIGHT = 180
private val VIDEO_CODECS = listOf("avc", "hvc", "hev", "dvh", "dva", "av01", "vp9", "vp09")
