package com.nuvio.app.features.telegram.live

class UnsupportedLiveMediaException(message: String) : Exception(message)

/**
 * ShontiNuvio: turns one part of a Telegram live broadcast (RTMP stream of a channel) into HLS fMP4.
 *
 * Telegram sends a live broadcast as one-second parts: a small header (tgcalls VideoStreamingPart) followed by a
 * complete MP4 file with H.264 video and AAC audio, each on its own zero-based timeline. Players cannot chain
 * plain MP4 files, so each part's samples are copied (no decoding) into a fragment (moof + mdat) placed on one
 * continuous one-second clock, with an initialization segment (ftyp + moov) shared by parts of the same format.
 * Same design as StreamGram's live-tv branch (GPL-3.0, ohadhaviv92/streamgram, live-remux.ts); ported from the
 * ShontiNuvio TV app to plain Kotlin so Android and iPhone share it.
 */
object TelegramLiveRemuxer {

    class Part(
        val init: ByteArray,
        val media: ByteArray,
        /** Changes when the format changes (size, codec settings): a new init segment and a discontinuity. */
        val signature: String,
        val startsWithKeyframe: Boolean,
    )

    /** Strips Telegram's part header; returns the MP4 file inside. */
    fun unwrap(data: ByteArray): ByteArray {
        var pos = 0
        fun fail(): Nothing = throw UnsupportedLiveMediaException("Unsupported Telegram live container")
        fun int(): Int {
            if (data.size - pos < 4) fail()
            val v = (data[pos].toInt() and 0xff) or ((data[pos + 1].toInt() and 0xff) shl 8) or
                ((data[pos + 2].toInt() and 0xff) shl 16) or ((data[pos + 3].toInt() and 0xff) shl 24)
            pos += 4
            return v
        }
        fun string(): String {
            if (pos >= data.size) fail()
            val start = pos
            var size = data[pos++].toInt() and 0xff
            if (size == 254) {
                if (data.size - pos < 3) fail()
                size = (data[pos].toInt() and 0xff) or ((data[pos + 1].toInt() and 0xff) shl 8) or
                    ((data[pos + 2].toInt() and 0xff) shl 16)
                pos += 3
            } else if (size == 255) fail()
            val offset = pos
            val end = offset + size
            if (end > data.size) fail()
            val value = data.decodeToString(offset, end)
            val next = start + ((end - start + 3) / 4) * 4
            if (next > data.size) fail()
            pos = next
            return value
        }
        if (int() != 0xa12e810d.toInt() || string() != "mp4") fail()
        int() // active mask
        val events = int()
        if (events !in 0..100) fail()
        repeat(events) { int(); string(); int(); int() }
        val at = pos
        if (at + 8 > data.size || ascii(data, at + 4, 4) != "ftyp") fail()
        return data.copyOfRange(at, data.size)
    }

    /** Remuxes a Telegram part; [sequence] places it on the continuous clock (second number [sequence]). */
    fun remux(part: ByteArray, sequence: Long): Part = remuxMp4(unwrap(part), sequence)

    private fun ascii(data: ByteArray, at: Int, length: Int): String =
        CharArray(length) { (data[at + it].toInt() and 0xff).toChar() }.concatToString()

    // region MP4 reading

    private class Box(val type: String, val start: Int, val headerSize: Int, val end: Int) {
        val bodyStart get() = start + headerSize
    }

    private fun children(data: ByteArray, from: Int, to: Int): List<Box> {
        val boxes = ArrayList<Box>()
        var at = from
        while (at + 8 <= to) {
            var size = u32(data, at)
            val type = ascii(data, at + 4, 4)
            var header = 8
            if (size == 1L) {
                if (at + 16 > to) break
                size = u64(data, at + 8)
                header = 16
            } else if (size == 0L) size = (to - at).toLong()
            if (size < header || at + size > to) throw UnsupportedLiveMediaException("Invalid live MP4 data")
            boxes += Box(type, at, header, (at + size).toInt())
            at += size.toInt()
        }
        return boxes
    }

    private fun List<Box>.find(type: String) = firstOrNull { it.type == type }
    private fun child(data: ByteArray, box: Box, type: String): Box? = children(data, box.bodyStart, box.end).find(type)

    private fun u32(data: ByteArray, at: Int): Long =
        ((data[at].toLong() and 0xff) shl 24) or ((data[at + 1].toLong() and 0xff) shl 16) or
            ((data[at + 2].toLong() and 0xff) shl 8) or (data[at + 3].toLong() and 0xff)

    private fun u64(data: ByteArray, at: Int): Long = (u32(data, at) shl 32) or u32(data, at + 4)

    private class Sample(val offset: Long, val size: Int, var dts: Long, var duration: Long, val cto: Int, val sync: Boolean)

    private class Track(
        val id: Int,
        val handler: String,
        val timescale: Long,
        val trak: Box,
        val samples: List<Sample>,
    )

    private fun readTrack(data: ByteArray, trak: Box): Track? {
        val tkhd = child(data, trak, "tkhd") ?: return null
        val version = data[tkhd.bodyStart].toInt()
        val id = u32(data, tkhd.bodyStart + if (version == 1) 20 else 12).toInt()
        val mdia = child(data, trak, "mdia") ?: return null
        val mdhd = child(data, mdia, "mdhd") ?: return null
        val timescale = u32(data, mdhd.bodyStart + if (data[mdhd.bodyStart].toInt() == 1) 20 else 12)
        val hdlr = child(data, mdia, "hdlr") ?: return null
        val handler = ascii(data, hdlr.bodyStart + 8, 4)
        val stbl = child(data, mdia, "minf")?.let { child(data, it, "stbl") } ?: return null
        val boxes = children(data, stbl.bodyStart, stbl.end)

        // Sample sizes.
        val stsz = boxes.find("stsz") ?: throw UnsupportedLiveMediaException("Missing sample sizes")
        val fixedSize = u32(data, stsz.bodyStart + 4).toInt()
        val count = u32(data, stsz.bodyStart + 8).toInt()
        if (count <= 0 || count > 2000) throw UnsupportedLiveMediaException("Unsupported live sample count")
        val sizes = IntArray(count) { if (fixedSize != 0) fixedSize else u32(data, stsz.bodyStart + 12 + it * 4).toInt() }

        // Chunk offsets.
        val chunkOffsets: LongArray = boxes.find("stco")?.let { box ->
            val n = u32(data, box.bodyStart + 4).toInt()
            LongArray(n) { u32(data, box.bodyStart + 8 + it * 4) }
        } ?: boxes.find("co64")?.let { box ->
            val n = u32(data, box.bodyStart + 4).toInt()
            LongArray(n) { u64(data, box.bodyStart + 8 + it * 8) }
        } ?: throw UnsupportedLiveMediaException("Missing chunk offsets")

        // Samples per chunk.
        val stsc = boxes.find("stsc") ?: throw UnsupportedLiveMediaException("Missing sample-to-chunk")
        val stscCount = u32(data, stsc.bodyStart + 4).toInt()
        val firstChunks = IntArray(stscCount) { u32(data, stsc.bodyStart + 8 + it * 12).toInt() }
        val perChunk = IntArray(stscCount) { u32(data, stsc.bodyStart + 12 + it * 12).toInt() }
        val offsets = LongArray(count)
        var sample = 0
        for (chunk in chunkOffsets.indices) {
            var entry = 0
            for (i in firstChunks.indices) if (firstChunks[i] <= chunk + 1) entry = i
            var at = chunkOffsets[chunk]
            repeat(perChunk.getOrElse(entry) { 0 }) {
                if (sample < count) {
                    offsets[sample] = at
                    at += sizes[sample]
                    sample++
                }
            }
        }
        if (sample < count) throw UnsupportedLiveMediaException("Incomplete sample table")

        // Decode times.
        val stts = boxes.find("stts") ?: throw UnsupportedLiveMediaException("Missing decode times")
        val durations = LongArray(count)
        run {
            var index = 0
            val n = u32(data, stts.bodyStart + 4).toInt()
            for (i in 0 until n) {
                val c = u32(data, stts.bodyStart + 8 + i * 8).toInt()
                val d = u32(data, stts.bodyStart + 12 + i * 8)
                repeat(c) { if (index < count) durations[index++] = d }
            }
        }

        // Composition offsets (B-frames).
        val ctos = IntArray(count)
        boxes.find("ctts")?.let { ctts ->
            var index = 0
            val n = u32(data, ctts.bodyStart + 4).toInt()
            for (i in 0 until n) {
                val c = u32(data, ctts.bodyStart + 8 + i * 8).toInt()
                val o = u32(data, ctts.bodyStart + 12 + i * 8).toInt() // signed when version 1, same bits
                repeat(c) { if (index < count) ctos[index++] = o }
            }
        }

        // Keyframes; no stss means every sample is one.
        val sync = BooleanArray(count) { true }
        boxes.find("stss")?.let { stss ->
            sync.fill(false)
            val n = u32(data, stss.bodyStart + 4).toInt()
            for (i in 0 until n) {
                val number = u32(data, stss.bodyStart + 8 + i * 4).toInt()
                if (number in 1..count) sync[number - 1] = true
            }
        }

        var dts = 0L
        val samples = List(count) { i ->
            Sample(offsets[i], sizes[i], dts, durations[i], ctos[i], sync[i]).also { dts += durations[i] }
        }
        return Track(id, handler, timescale, trak, samples)
    }

    // endregion

    // region MP4 writing

    /** A growable byte buffer (big-endian writes). */
    private class Out {
        private var buf = ByteArray(256)
        private var size = 0

        private fun ensure(extra: Int) {
            if (size + extra <= buf.size) return
            var next = buf.size * 2
            while (next < size + extra) next *= 2
            buf = buf.copyOf(next)
        }

        fun u8(v: Int) { ensure(1); buf[size++] = v.toByte() }
        fun u16(v: Int) { u8(v shr 8); u8(v) }
        fun u32(v: Long) { u8((v shr 24).toInt()); u8((v shr 16).toInt()); u8((v shr 8).toInt()); u8(v.toInt()) }
        fun u32(v: Int) = u32(v.toLong())
        fun u64(v: Long) { u32(v ushr 32); u32(v and 0xffffffffL) }
        fun raw(b: ByteArray, from: Int = 0, to: Int = b.size) {
            val n = to - from
            ensure(n)
            b.copyInto(buf, size, from, to)
            size += n
        }
        fun ascii(s: String) { s.forEach { u8(it.code) } }
        fun toByteArray(): ByteArray = buf.copyOf(size)
    }

    private fun box(type: String, body: Out.() -> Unit): ByteArray {
        val inner = Out().apply(body).toByteArray()
        return Out().apply { u32(8 + inner.size); ascii(type); raw(inner) }.toByteArray()
    }

    private fun fullBox(type: String, version: Int, flags: Int, body: Out.() -> Unit): ByteArray =
        box(type) { u8(version); u8(flags shr 16); u8(flags shr 8); u8(flags); body() }

    /** Copies [container] with its children rewritten by [map] (null drops a child, the same bytes keep it). */
    private fun rewrite(data: ByteArray, container: Box, map: (Box) -> ByteArray?): ByteArray {
        val out = Out()
        val kids = children(data, container.bodyStart, container.end)
        val body = Out().apply { kids.forEach { kid -> map(kid)?.let { raw(it) } } }.toByteArray()
        out.u32(8 + body.size)
        out.ascii(container.type)
        out.raw(body)
        return out.toByteArray()
    }

    private fun copy(data: ByteArray, box: Box) = data.copyOfRange(box.start, box.end)

    private val emptyTables = listOf(
        fullBox("stts", 0, 0) { u32(0) },
        fullBox("stsc", 0, 0) { u32(0) },
        fullBox("stsz", 0, 0) { u32(0); u32(0) },
        fullBox("stco", 0, 0) { u32(0) },
    )

    /** A track box for fragments: no edit list, no sample tables, no durations (live has none). */
    private fun fragmentTrak(data: ByteArray, trak: Box): ByteArray = rewrite(data, trak) { kid ->
        when (kid.type) {
            "edts" -> null
            "mdia" -> rewrite(data, kid) { m ->
                when (m.type) {
                    "minf" -> rewrite(data, m) { n ->
                        if (n.type == "stbl") {
                            val stsd = child(data, n, "stsd") ?: throw UnsupportedLiveMediaException("Missing sample description")
                            Out().apply {
                                val tables = emptyTables.fold(copy(data, stsd)) { acc, b -> acc + b }
                                u32(8 + tables.size); ascii("stbl"); raw(tables)
                            }.toByteArray()
                        } else copy(data, n)
                    }
                    else -> copy(data, m)
                }
            }
            else -> copy(data, kid)
        }
    }

    private val ftyp: ByteArray = box("ftyp") { ascii("iso6"); u32(0); ascii("iso6"); ascii("iso5"); ascii("mp41") }

    private fun remuxMp4(mp4: ByteArray, sequence: Long): Part {
        val top = children(mp4, 0, mp4.size)
        val moov = top.find("moov") ?: throw UnsupportedLiveMediaException("Missing movie box")
        val traks = children(mp4, moov.bodyStart, moov.end).filter { it.type == "trak" }
        val tracks = traks.mapNotNull { readTrack(mp4, it) }.filter { it.handler == "vide" || it.handler == "soun" }
        val video = tracks.filter { it.handler == "vide" }
        val audio = tracks.filter { it.handler == "soun" }
        if (video.size != 1 || audio.size > 1) throw UnsupportedLiveMediaException("Live playback needs one video track")
        val used = video + audio

        // The format's fingerprint: track ids, timescales and sample descriptions (codec settings, size).
        val signature = used.joinToString("|") { track ->
            val stsd = child(mp4, track.trak, "mdia")?.let { child(mp4, it, "minf") }?.let { child(mp4, it, "stbl") }
                ?.let { child(mp4, it, "stsd") }
            val described = stsd?.let { copy(mp4, it) }
            "${track.id}:${track.timescale}:${described?.size ?: 0}:${described?.contentHashCode() ?: 0}"
        }

        // Each part is one second: the last sample of every track runs to the end of it (Telegram MP4s can give
        // the final sample a one-tick duration). A track running a little past the second keeps its own durations.
        used.forEach { track ->
            val last = track.samples.last()
            if (track.timescale <= 0 || last.dts >= track.timescale * 2) throw UnsupportedLiveMediaException("Unsupported live segment duration")
            if (last.dts < track.timescale) last.duration = track.timescale - last.dts
        }

        val mvhd = children(mp4, moov.bodyStart, moov.end).find("mvhd") ?: throw UnsupportedLiveMediaException("Missing movie header")
        val trex = used.map { track ->
            fullBox("trex", 0, 0) { u32(track.id); u32(1); u32(0); u32(0); u32(0) }
        }
        val mvex = box("mvex") { trex.forEach { raw(it) } }
        val init = ftyp + box("moov") {
            raw(copy(mp4, mvhd))
            used.forEach { raw(fragmentTrak(mp4, it.trak)) }
            raw(mvex)
        }

        // One fragment: moof (a traf per track) then mdat with video samples, then audio samples.
        fun trafs(dataOffsets: List<Int>): ByteArray = used.mapIndexed { index, track ->
            box("traf") {
                raw(fullBox("tfhd", 0, 0x020000) { u32(track.id) }) // default-base-is-moof
                raw(fullBox("tfdt", 1, 0) { u64(sequence * track.timescale) })
                raw(fullBox("trun", 1, 0x000001 or 0x000100 or 0x000200 or 0x000400 or 0x000800) {
                    u32(track.samples.size)
                    u32(dataOffsets[index])
                    track.samples.forEach { s ->
                        u32(s.duration)
                        u32(s.size)
                        u32(if (track.handler == "soun" || s.sync) 0x02000000 else 0x01010000)
                        u32(s.cto)
                    }
                })
            }
        }.fold(ByteArray(0)) { acc, b -> acc + b }

        val mfhd = fullBox("mfhd", 0, 0) { u32(((sequence and 0x7fffffffL) + 1)) }
        val provisional = trafs(used.map { 0 })
        val moofSize = 8 + mfhd.size + provisional.size
        val trackBytes = used.map { it.samples.sumOf { s -> s.size } }
        val offsets = used.indices.map { i -> moofSize + 8 + trackBytes.take(i).sum() }
        val moofOut = box("moof") { raw(mfhd); raw(trafs(offsets)) }
        if (moofOut.size != moofSize) throw IllegalStateException("moof size changed")
        val mdatBody = Out()
        used.forEach { track ->
            track.samples.forEach { s ->
                val end = s.offset + s.size
                if (s.offset < 0 || end > mp4.size) throw UnsupportedLiveMediaException("Live sample outside the file")
                mdatBody.raw(mp4, s.offset.toInt(), end.toInt())
            }
        }
        val mdatBytes = mdatBody.toByteArray()
        val mdat = Out().apply { u32(8 + mdatBytes.size); ascii("mdat"); raw(mdatBytes) }.toByteArray()

        return Part(
            init = init,
            media = moofOut + mdat,
            signature = signature,
            startsWithKeyframe = video.first().samples.first().sync,
        )
    }

    // endregion
}
