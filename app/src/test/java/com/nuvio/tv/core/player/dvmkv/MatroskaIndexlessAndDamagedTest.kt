package com.nuvio.tv.core.player.dvmkv

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.Log
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

/** Seeking in files without Cues, and playing on after a damaged spot. One Cluster is one second. */
class MatroskaIndexlessAndDamagedTest {

    /** The default logger needs android.util.Log.getStackTraceString, which is null in unit tests. */
    @Before
    fun silenceLog() = Log.setLogger(object : Log.Logger {
        override fun d(tag: String, message: String, throwable: Throwable?) = Unit
        override fun i(tag: String, message: String, throwable: Throwable?) = Unit
        override fun w(tag: String, message: String, throwable: Throwable?) = Unit
        override fun e(tag: String, message: String, throwable: Throwable?) = Unit
    })

    @After
    fun restoreLog() = Log.setLogger(Log.Logger.DEFAULT)

    @Test
    fun `a file without cues is seekable`() {
        val file = mkv(clusters = 60)
        val session = Session(file.bytes)
        session.readToEnd()
        val map = session.output.seekMap!!
        assertTrue(map.isSeekable)
        assertEquals(60_000_000L, map.durationUs)
        assertEquals((0 until 60).map { it * SECOND_US }, session.output.videoTimes)

        val point = map.getSeekPoints(30 * SECOND_US).first
        assertEquals(30 * SECOND_US, point.timeUs)
        session.seek(point.position, point.timeUs)
        session.readToEnd()
        val times = session.output.videoTimes
        assertTrue("landed at ${times.first()}", times.first() in 25 * SECOND_US..30 * SECOND_US)
        assertEquals(59 * SECOND_US, times.last())
    }

    @Test
    fun `seeking to the start and the end stays inside the file`() {
        val file = mkv(clusters = 60)
        val session = Session(file.bytes)
        session.readToEnd()
        val map = session.output.seekMap!!
        assertEquals(file.clusterStarts.first().toLong(), map.getSeekPoints(0).first.position)
        assertTrue(map.getSeekPoints(60 * SECOND_US).first.position < file.bytes.size)
    }

    @Test
    fun `a file without a duration stays unseekable`() {
        val session = Session(mkv(clusters = 5, withDuration = false).bytes)
        session.readToEnd()
        assertFalse(session.output.seekMap!!.isSeekable)
        assertEquals(5, session.output.videoTimes.size)
    }

    @Test
    fun `a missing piece is skipped`() {
        val file = mkv(clusters = 60)
        // From the middle of Cluster 20 to the middle of Cluster 23.
        file.bytes.fill(0, file.clusterStarts[20] + 100, file.clusterStarts[23] + 100)
        val session = Session(file.bytes)
        session.readToEnd()
        val seconds = session.output.videoTimes.map { it / SECOND_US }
        assertTrue(seconds.containsAll((0L..19L).toList()))
        assertTrue(seconds.containsAll((24L..59L).toList()))
        assertFalse(seconds.contains(22L))
    }

    @Test
    fun `frames that build on a lost one wait for a keyframe`() {
        val file = mkv(clusters = 60, keyframeEvery = 10)
        file.bytes.fill(0, file.clusterStarts[20] + 100, file.clusterStarts[23] + 100)
        val session = Session(file.bytes)
        session.readToEnd()
        val seconds = session.output.videoTimes.map { it / SECOND_US }
        assertEquals(30L, seconds.first { it > 23 })
        assertEquals(59L, seconds.last())
    }

    @Test
    fun `an impossible element size is skipped`() {
        val file = mkv(clusters = 60)
        // The size of the frame element, right after the Timestamp of Cluster 20.
        val block = file.clusterStarts[20] + file.blockOffset
        assertEquals(0xA3.toByte(), file.bytes[block])
        byteArrayOf(0x01, 0x7F, 0x7F, 0x7F, 0x7F, 0x7F, 0x7F, 0x7F).copyInto(file.bytes, block + 1)
        val session = Session(file.bytes)
        session.readToEnd()
        assertEquals((0L until 60L) - 20L, session.output.videoTimes.map { it / SECOND_US })
    }

    @Test
    fun `a file that is damaged to its end reports the error`() {
        val file = mkv(clusters = 60, payload = 200_000)
        file.bytes.fill(0, file.clusterStarts[10] + 100, file.bytes.size)
        val session = Session(file.bytes)
        try {
            session.readToEnd()
            fail("a movie that lost most of its length counted as finished")
        } catch (e: IOException) {
            assertTrue(session.output.videoTimes.size >= 10)
        }
    }

    @Test
    fun `random garbage anywhere among the frames never ends playback`() {
        val file = mkv(clusters = 60, payload = 100_000)
        for (seed in 1..200) {
            val random = Random(seed)
            val damaged = file.bytes.copyOf()
            // Right at the elements of a Cluster, where garbage does the most harm.
            val from = file.clusterStarts[random.nextInt(2, 40)] + random.nextInt(-50, 20)
            for (i in from until from + random.nextInt(1, 2_000)) damaged[i] = random.nextInt(256).toByte()
            val session = Session(damaged)
            session.readToEnd()
            val seconds = session.output.videoTimes.map { it / SECOND_US }
            assertTrue("seed $seed: $seconds", seconds.containsAll(listOf(0L, 1L, 58L, 59L)))
        }
    }

    // --- Extraction ---

    private class Session(private val file: ByteArray) {
        val output = Output()
        private val extractor = MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, 0, null).also { it.init(output) }
        private var position = 0L

        fun seek(position: Long, timeUs: Long) {
            extractor.seek(position, timeUs)
            output.videoTimes.clear()
            this.position = position
        }

        fun readToEnd() {
            val holder = PositionHolder()
            var input = inputAt(position)
            repeat(100_000) {
                when (extractor.read(input, holder)) {
                    Extractor.RESULT_END_OF_INPUT -> return
                    Extractor.RESULT_SEEK -> input = inputAt(holder.position)
                }
            }
            fail("never reached the end")
        }

        private fun inputAt(start: Long): DefaultExtractorInput {
            var cursor = start.toInt()
            val reader = DataReader { buffer, offset, length ->
                if (cursor >= file.size) return@DataReader C.RESULT_END_OF_INPUT
                val n = minOf(length, file.size - cursor)
                file.copyInto(buffer, offset, cursor, cursor + n)
                cursor += n
                n
            }
            return DefaultExtractorInput(reader, start, file.size.toLong())
        }
    }

    private class Output : ExtractorOutput {
        var seekMap: SeekMap? = null
        val videoTimes = mutableListOf<Long>()

        override fun track(id: Int, type: Int): TrackOutput = Track(type)
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }

        private inner class Track(private val type: Int) : TrackOutput {
            private val scratch = ByteArray(4096)

            override fun format(format: Format) = Unit

            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
                input.read(scratch, 0, minOf(length, scratch.size))

            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
                data.skipBytes(length)
            }

            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                if (type == C.TRACK_TYPE_VIDEO) videoTimes += timeUs
            }
        }
    }

    // --- Files ---

    private class Mkv(val bytes: ByteArray, val clusterStarts: List<Int>, val blockOffset: Int)

    private fun mkv(clusters: Int, keyframeEvery: Int = 1, payload: Int = 2_000, withDuration: Boolean = true): Mkv {
        val header = element(0x1A45DFA3, uint(0x42F7, 1) + element(0x4282, "matroska".toByteArray()) + uint(0x4285, 2))
        val duration = if (withDuration) float(0x4489, clusters * 1000.0) else ByteArray(0)
        val info = element(0x1549A966, uint(0x2AD7B1, 1_000_000) + duration)
        val tracks = element(
            0x1654AE6B,
            element(
                0xAE,
                uint(0xD7, 1) + uint(0x73C5, 1) + uint(0x83, 1) + element(0x86, "V_VP9".toByteArray()) +
                    element(0xE0, uint(0xB0, 64) + uint(0xBA, 48))
            )
        )
        val frame = ByteArray(payload) { 0x55 }
        val bodies = (0 until clusters).map { i ->
            val flags = if (i % keyframeEvery == 0) 0x80.toByte() else 0
            element(0x1F43B675, uint(0xE7, i * 1000L, width = 4) + element(0xA3, byteArrayOf(0x81.toByte(), 0, 0, flags) + frame))
        }
        val head = info + tracks
        val segment = element(0x18538067, bodies.fold(head) { all, cluster -> all + cluster })
        val file = header + segment
        var at = file.size - bodies.sumOf { it.size }
        val starts = bodies.map { body -> at.also { at += body.size } }
        // ID and size of the Cluster, then the 6 bytes of its Timestamp.
        val clusterHeader = 4 + sizeBytes(bodies[0].size.toLong() - 4).size
        return Mkv(file, starts, clusterHeader + 6)
    }

    private fun element(id: Int, content: ByteArray): ByteArray = idBytes(id) + sizeBytes(content.size.toLong()) + content

    private fun uint(id: Int, value: Long, width: Int = 4): ByteArray =
        element(id, ByteArray(width) { i -> (value ushr (8 * (width - 1 - i))).toByte() })

    private fun float(id: Int, value: Double): ByteArray {
        val bits = java.lang.Double.doubleToLongBits(value)
        return element(id, ByteArray(8) { i -> (bits ushr (8 * (7 - i))).toByte() })
    }

    private fun idBytes(id: Int): ByteArray {
        val length = (32 - Integer.numberOfLeadingZeros(id) + 7) / 8
        return ByteArray(length) { i -> (id ushr (8 * (length - 1 - i))).toByte() }
    }

    private fun sizeBytes(size: Long): ByteArray {
        var length = 1
        while (size >= (1L shl (7 * length)) - 1) length++
        val bytes = ByteArray(length) { i -> (size ushr (8 * (length - 1 - i))).toByte() }
        bytes[0] = (bytes[0].toInt() or (0x80 ushr (length - 1))).toByte()
        return bytes
    }

    private companion object {
        const val SECOND_US = 1_000_000L
    }
}
