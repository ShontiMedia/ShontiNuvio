package com.nuvio.app.features.music

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.EOFException

/**
 * Reads a YouTube song in pieces of 1 MB. Asked for the whole file at once, YouTube sends it little faster than it
 * plays, so the song was never loaded ahead and the next one was made ready only near the end. Anything that isn't
 * a YouTube file of a known size passes through as it is.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class MusicPiecesDataSource(private val upstream: DataSource) : DataSource {
    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = MusicPiecesDataSource(upstream.createDataSource())
    }

    /** The song being read in pieces; null: passed through. */
    private var spec: DataSpec? = null
    private var position = 0L
    private var end = 0L
    private var pieceEnd = 0L

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val size = songSize(dataSpec.uri.toString())
        if (size == null) {
            spec = null
            return upstream.open(dataSpec)
        }
        if (dataSpec.position > size) throw DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        spec = dataSpec
        position = dataSpec.position
        end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size else minOf(size, position + dataSpec.length)
        pieceEnd = position
        if (position < end) openPiece()
        return end - position
    }

    private fun openPiece() {
        val whole = checkNotNull(spec)
        pieceEnd = minOf(position + PIECE_BYTES, end)
        upstream.open(
            whole.buildUpon()
                .setUri(Uri.parse("${whole.uri}&range=$position-${pieceEnd - 1}"))
                .setPosition(0)
                .setLength(C.LENGTH_UNSET.toLong())
                .build()
        )
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (spec == null) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        if (position >= pieceEnd) {
            upstream.close()
            openPiece()
        }
        val read = upstream.read(buffer, offset, minOf(length.toLong(), pieceEnd - position).toInt())
        // Cut short: an error, so that the player asks again from here instead of ending the song.
        if (read == C.RESULT_END_OF_INPUT) throw EOFException("song piece ended at $position of $pieceEnd")
        position += read
        return read
    }

    override fun getUri(): Uri? = spec?.uri ?: upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        spec = null
        upstream.close()
    }

    companion object {
        const val PIECE_BYTES = 1024L * 1024

        /** The size a YouTube file link names (its `clen` value); null for any other link. */
        fun songSize(url: String): Long? {
            val host = url.substringAfter("://", "").substringBefore('/')
            if (!host.endsWith(".googlevideo.com")) return null
            val values = url.substringAfter('?', "").split('&')
            if (values.any { it.startsWith("range=") }) return null
            return values.firstOrNull { it.startsWith("clen=") }?.substring(5)?.toLongOrNull()?.takeIf { it > 0 }
        }
    }
}
