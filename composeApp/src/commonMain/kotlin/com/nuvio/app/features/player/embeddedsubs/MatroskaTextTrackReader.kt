package com.nuvio.app.features.player.embeddedsubs

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * ShontiNuvio: reads the whole text of a subtitle track that sits inside a Matroska (MKV/WebM) video, without playing
 * or downloading the video. Only HTTP range reads are used:
 *
 *  1. the file head (EBML header, SeekHead, Info, Tracks) and the Cues index,
 *  2. then, for every Cue of the chosen subtitle track, a small window around the block that CueClusterPosition +
 *     CueRelativePosition point at (neighbouring blocks share one request).
 *
 * mkvmerge indexes every subtitle frame with its relative position, so a normal remux gives the whole track in a few
 * hundred small requests (a few MB). Files whose Cues lack the relative position, or text tracks that are encrypted or
 * compressed in a way we do not read, return null with a reason (the caller simply does nothing).
 *
 * Pure Kotlin on purpose (no Android types): the phone app shares the same code. Zlib is passed in by the caller.
 */
class MatroskaTextTrackReader(
    private val source: RangeSource,
    /** Inflates a zlib-compressed block (ContentCompAlgo 0); null when the platform has no inflater. */
    private val inflate: ((ByteArray) -> ByteArray?)? = null,
    private val log: (String) -> Unit = {},
) {
    /** One HTTP range read. Returns the bytes read (shorter at the end of the file), or null when it failed. */
    fun interface RangeSource {
        suspend fun read(start: Long, length: Int): ByteArray?
    }

    data class TextTrack(
        val number: Long,
        val codecId: String,
        /** ISO 639-2 (Matroska Language), e.g. "eng". */
        val language: String,
        /** BCP 47 (LanguageIETF), e.g. "en-US", when the file has it. */
        val languageIetf: String?,
        val name: String?,
        val forced: Boolean,
        val hearingImpaired: Boolean,
        val commentary: Boolean,
        val isText: Boolean,
        val compression: Compression?,
        val encrypted: Boolean,
        val assTextField: Int,
    )

    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    data class Result(val track: TextTrack, val cues: List<Cue>, val requests: Int, val bytes: Long)

    sealed class Outcome {
        data class Ok(val result: Result) : Outcome()
        data class Skipped(val reason: String, val tracks: List<TextTrack> = emptyList()) : Outcome()
    }

    class Compression(val algo: Long, val settings: ByteArray?)

    private var requests = 0
    private var bytes = 0L

    /**
     * Reads the file's subtitle tracks, lets [choose] pick one (null = none worth sending), and returns its cues.
     */
    suspend fun read(choose: (List<TextTrack>) -> TextTrack?): Outcome {
        val head = fetch(0L, HEAD_BYTES) ?: return Outcome.Skipped("head-read-failed")
        if (head.size < 64 || readId(head, 0)?.first != ID_EBML) return Outcome.Skipped("not-matroska")
        val ebml = element(head, 0, head.size) ?: return Outcome.Skipped("bad-ebml-header")
        val segment = element(head, ebml.end, Int.MAX_VALUE, allowUnknownSize = true) ?: return Outcome.Skipped("no-segment")
        if (segment.id != ID_SEGMENT) return Outcome.Skipped("no-segment")
        val segDataStart = segment.dataStart.toLong()

        // Top-level elements found in the head, then the SeekHead's pointers (relative to the Segment payload).
        val positions = mutableMapOf<Long, Long>()
        var offset = segment.dataStart
        while (offset < head.size - 12) {
            val el = element(head, offset, Int.MAX_VALUE, allowUnknownSize = true) ?: break
            if (el.id == ID_CLUSTER || el.size < 0) break
            if (el.id !in positions) positions[el.id] = el.start.toLong()
            if (el.id == ID_SEEK_HEAD && el.end <= head.size) {
                parseSeekHead(head, el).forEach { (id, rel) -> if (id !in positions) positions[id] = segDataStart + rel }
            }
            offset = el.end
        }
        positions[ID_SEEK_HEAD]?.let { pos ->
            if (pos >= head.size) {
                val bytes = fetchElement(pos, ID_SEEK_HEAD, MAX_SEEK_HEAD) ?: return@let
                val el = element(bytes, 0, bytes.size) ?: return@let
                parseSeekHead(bytes, el).forEach { (id, rel) -> if (id !in positions) positions[id] = segDataStart + rel }
            }
        }

        val scaleNs = positions[ID_INFO]
            ?.let { elementBytes(head, it, ID_INFO, MAX_INFO) }
            ?.let { parseTimestampScale(it) }
            ?: DEFAULT_SCALE_NS
        val tracksBytes = positions[ID_TRACKS]?.let { elementBytes(head, it, ID_TRACKS, MAX_TRACKS) }
            ?: return Outcome.Skipped("no-tracks")
        val tracks = parseTracks(tracksBytes)
        if (tracks.isEmpty()) return Outcome.Skipped("no-subtitle-tracks")
        val chosen = choose(tracks) ?: return Outcome.Skipped("no-wanted-track", tracks)
        if (!chosen.isText) return Outcome.Skipped("image-track", tracks)
        if (chosen.encrypted) return Outcome.Skipped("encrypted-track", tracks)
        chosen.compression?.let { c ->
            if (c.algo == 0L && inflate == null) return Outcome.Skipped("zlib-unsupported", tracks)
            if (c.algo != 0L && c.algo != 3L) return Outcome.Skipped("compression-${c.algo}", tracks)
        }

        val cuesPos = positions[ID_CUES] ?: return Outcome.Skipped("no-cues-index", tracks)
        val cuesBytes = elementBytes(head, cuesPos, ID_CUES, MAX_CUES) ?: return Outcome.Skipped("cues-read-failed", tracks)
        val points = parseCuePoints(cuesBytes, chosen.number)
        if (points.size < MIN_CUES) return Outcome.Skipped("few-indexed-cues-${points.size}", tracks)
        val withRelative = points.count { it.relativePos != null }
        if (withRelative < points.size * 0.9) return Outcome.Skipped("no-relative-positions-$withRelative/${points.size}", tracks)

        val cues = readBlocks(points.filter { it.relativePos != null }, chosen, segDataStart, scaleNs)
            ?: return Outcome.Skipped("blocks-read-failed", tracks)
        if (cues.size < MIN_CUES) return Outcome.Skipped("few-cues-${cues.size}", tracks)
        log("read ${cues.size} cues of track ${chosen.number} (${chosen.language}) in $requests requests, $bytes bytes")
        return Outcome.Ok(Result(chosen, cues, requests, bytes))
    }

    // ---- blocks -------------------------------------------------------------------------------------------------

    private data class CuePoint(val timeTicks: Long, val clusterPos: Long, val relativePos: Long?, val durationTicks: Long?)

    private data class Window(val start: Long, val length: Int, val points: List<CuePoint>)

    private suspend fun readBlocks(points: List<CuePoint>, track: TextTrack, segDataStart: Long, scaleNs: Long): List<Cue>? {
        // A Cluster header is its 4-byte ID plus a 1..8-byte size: the block starts 5..12 bytes after the cluster
        // start, plus its relative position. Read from the earliest possible start with room for the block.
        val sorted = points.sortedBy { segDataStart + it.clusterPos + it.relativePos!! }
        val windows = mutableListOf<Window>()
        var current = mutableListOf<CuePoint>()
        var wStart = -1L
        var wEnd = -1L
        for (p in sorted) {
            val s = segDataStart + p.clusterPos + 5 + p.relativePos!!
            val e = s + 7 + BLOCK_WINDOW
            if (wStart >= 0 && s - wEnd <= MERGE_GAP && e - wStart <= MAX_WINDOW) {
                wEnd = maxOf(wEnd, e)
                current += p
            } else {
                if (wStart >= 0) windows += Window(wStart, (wEnd - wStart).toInt(), current)
                current = mutableListOf(p)
                wStart = s
                wEnd = e
            }
        }
        if (wStart >= 0) windows += Window(wStart, (wEnd - wStart).toInt(), current)
        if (windows.size > MAX_REQUESTS) {
            log("too many block windows: ${windows.size}")
            return null
        }

        val semaphore = Semaphore(PARALLEL)
        val parsed: List<List<Cue>?> = coroutineScope {
            windows.map { w ->
                async {
                    semaphore.withPermit {
                        fetch(w.start, w.length)?.let { data ->
                            w.points.mapNotNull { p -> blockCue(data, w.start, p, track, segDataStart, scaleNs) }
                        }
                    }
                }
            }.map { it.await() }
        }
        val failed = parsed.count { it == null }
        if (failed > windows.size / 10) {
            log("block reads failed: $failed/${windows.size}")
            return null
        }
        val cues = parsed.filterNotNull().flatten().sortedBy { it.startMs }.distinctBy { it.startMs to it.text }
        // Fill missing ends from the next line (capped), so the file never has zero-length lines.
        return cues.mapIndexed { i, c ->
            if (c.endMs > c.startMs) c else {
                val next = cues.getOrNull(i + 1)?.startMs ?: (c.startMs + DEFAULT_DURATION_MS)
                c.copy(endMs = minOf(next, c.startMs + DEFAULT_DURATION_MS).coerceAtLeast(c.startMs + 500))
            }
        }.filter { it.text.isNotBlank() }
    }

    private fun blockCue(data: ByteArray, dataStart: Long, p: CuePoint, track: TextTrack, segDataStart: Long, scaleNs: Long): Cue? {
        val clusterStart = segDataStart + p.clusterPos
        for (headerLen in HEADER_LEN_ORDER) {
            val abs = clusterStart + 4 + headerLen + p.relativePos!!
            val off = (abs - dataStart).toInt()
            if (off < 0 || off >= data.size - 4) continue
            val block = parseBlockAt(data, off, track.number) ?: continue
            val payload = decode(block.payload, track.compression) ?: return null
            val text = cueText(payload, track) ?: return null
            val startMs = ticksToMs(p.timeTicks, scaleNs)
            val durTicks = p.durationTicks ?: block.durationTicks
            val endMs = durTicks?.let { startMs + ticksToMs(it, scaleNs) } ?: startMs
            return Cue(startMs, endMs, text)
        }
        return null
    }

    private class Block(val payload: ByteArray, val durationTicks: Long?)

    /** A SimpleBlock or BlockGroup of [trackNumber] that starts exactly at [off]. */
    private fun parseBlockAt(data: ByteArray, off: Int, trackNumber: Long): Block? {
        val el = element(data, off, data.size) ?: return null
        return when (el.id) {
            ID_SIMPLE_BLOCK -> blockPayload(data, el.dataStart, el.end, trackNumber)?.let { Block(it, null) }
            ID_BLOCK_GROUP -> {
                var payload: ByteArray? = null
                var duration: Long? = null
                forEachChild(data, el) { child ->
                    when (child.id) {
                        ID_BLOCK -> payload = blockPayload(data, child.dataStart, child.end, trackNumber)
                        ID_BLOCK_DURATION -> duration = readUInt(data, child)
                    }
                }
                payload?.let { Block(it, duration) }
            }
            else -> null
        }
    }

    private fun blockPayload(data: ByteArray, start: Int, end: Int, trackNumber: Long): ByteArray? {
        if (end > data.size || end - start < 4) return null
        val (track, len) = readVint(data, start, stripMarker = true) ?: return null
        if (track != trackNumber) return null
        val flags = data[start + len + 2].toInt() and 0xFF
        if (flags and 0x06 != 0) return null // laced: never used for subtitles
        return data.copyOfRange(start + len + 3, end)
    }

    private fun decode(payload: ByteArray, compression: Compression?): ByteArray? = when (compression?.algo) {
        null -> payload
        3L -> (compression.settings ?: ByteArray(0)) + payload
        0L -> inflate?.invoke(payload)
        else -> null
    }

    private fun cueText(payload: ByteArray, track: TextTrack): String? {
        val raw = payload.decodeToString().trimEnd('\u0000')
        val codec = track.codecId.uppercase()
        val text = when {
            codec == "S_TEXT/ASS" || codec == "S_TEXT/SSA" || codec == "S_ASS" || codec == "S_SSA" -> assText(raw, track)
            codec == "S_TEXT/WEBVTT" -> raw.replace(Regex("<[^>]+>"), "")
            else -> raw
        } ?: return null
        return text.replace("\r\n", "\n").replace('\r', '\n').lines().map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("\n").takeIf { it.isNotBlank() }
    }

    /**
     * Matroska stores ASS events as "ReadOrder, Layer, Style, Name, MarginL, MarginR, MarginV, Effect, Text". Signs,
     * songs and karaoke (styles named so, or lines drawn with \p) are not dialogue and are left out.
     */
    private fun assText(raw: String, track: TextTrack): String? {
        val fields = raw.split(',', limit = track.assTextField + 1)
        if (fields.size <= track.assTextField) return null
        val style = fields.getOrNull(2)?.trim().orEmpty()
        if (NON_DIALOGUE_STYLE.containsMatchIn(style)) return null
        val text = fields[track.assTextField]
        if (Regex("""\\p[1-9]""").containsMatchIn(text)) return null
        return text.replace(Regex("""\{[^}]*\}"""), "")
            .replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
    }

    // ---- index & header parsing ---------------------------------------------------------------------------------

    private fun parseCuePoints(cues: ByteArray, trackNumber: Long): List<CuePoint> {
        val root = element(cues, 0, cues.size) ?: return emptyList()
        val out = ArrayList<CuePoint>()
        forEachChild(cues, root) { point ->
            if (point.id != ID_CUE_POINT) return@forEachChild
            var time: Long? = null
            val positions = mutableListOf<CuePoint>()
            forEachChild(cues, point) { child ->
                when (child.id) {
                    ID_CUE_TIME -> time = readUInt(cues, child)
                    ID_CUE_TRACK_POSITIONS -> {
                        var track: Long? = null
                        var cluster: Long? = null
                        var relative: Long? = null
                        var duration: Long? = null
                        forEachChild(cues, child) { f ->
                            when (f.id) {
                                ID_CUE_TRACK -> track = readUInt(cues, f)
                                ID_CUE_CLUSTER_POSITION -> cluster = readUInt(cues, f)
                                ID_CUE_RELATIVE_POSITION -> relative = readUInt(cues, f)
                                ID_CUE_DURATION -> duration = readUInt(cues, f)
                            }
                        }
                        if (track == trackNumber && cluster != null) positions += CuePoint(-1, cluster!!, relative, duration)
                    }
                }
            }
            val t = time ?: return@forEachChild
            positions.forEach { out += it.copy(timeTicks = t) }
        }
        return out.distinctBy { it.timeTicks to it.clusterPos }
    }

    private fun parseTracks(bytes: ByteArray): List<TextTrack> {
        val root = element(bytes, 0, bytes.size) ?: return emptyList()
        val out = mutableListOf<TextTrack>()
        forEachChild(bytes, root) { entry ->
            if (entry.id != ID_TRACK_ENTRY) return@forEachChild
            var number: Long? = null
            var type: Long? = null
            var codec = ""
            var language = "eng"
            var ietf: String? = null
            var name: String? = null
            var forced = false
            var hi = false
            var commentary = false
            var codecPrivate: String? = null
            var compression: Compression? = null
            var encrypted = false
            forEachChild(bytes, entry) { f ->
                when (f.id) {
                    ID_TRACK_NUMBER -> number = readUInt(bytes, f)
                    ID_TRACK_TYPE -> type = readUInt(bytes, f)
                    ID_CODEC_ID -> codec = readString(bytes, f)
                    ID_LANGUAGE -> language = readString(bytes, f)
                    ID_LANGUAGE_IETF -> ietf = readString(bytes, f)
                    ID_NAME -> name = readString(bytes, f)
                    ID_FLAG_FORCED -> forced = readUInt(bytes, f) == 1L
                    ID_FLAG_HEARING_IMPAIRED -> hi = readUInt(bytes, f) == 1L
                    ID_FLAG_COMMENTARY -> commentary = readUInt(bytes, f) == 1L
                    ID_CODEC_PRIVATE -> codecPrivate = bytes.copyOfRange(f.dataStart, minOf(f.end, bytes.size, f.dataStart + 16_384)).decodeToString()
                    ID_CONTENT_ENCODINGS -> forEachChild(bytes, f) { enc ->
                        if (enc.id != ID_CONTENT_ENCODING) return@forEachChild
                        forEachChild(bytes, enc) { e ->
                            when (e.id) {
                                ID_CONTENT_ENCRYPTION -> encrypted = true
                                ID_CONTENT_COMPRESSION -> {
                                    var algo = 0L
                                    var settings: ByteArray? = null
                                    forEachChild(bytes, e) { c ->
                                        when (c.id) {
                                            ID_CONTENT_COMP_ALGO -> algo = readUInt(bytes, c) ?: 0L
                                            ID_CONTENT_COMP_SETTINGS -> settings = bytes.copyOfRange(c.dataStart, minOf(c.end, bytes.size))
                                        }
                                    }
                                    compression = Compression(algo, settings)
                                }
                            }
                        }
                    }
                }
            }
            if (type != TRACK_TYPE_SUBTITLE || number == null) return@forEachChild
            val upper = codec.uppercase()
            val isText = upper.startsWith("S_TEXT/") || upper == "S_ASS" || upper == "S_SSA"
            out += TextTrack(
                number = number!!,
                codecId = codec,
                language = language,
                languageIetf = ietf,
                name = name,
                forced = forced,
                hearingImpaired = hi || (name?.contains(Regex("""\bSDH\b|hearing|\bCC\b""", RegexOption.IGNORE_CASE)) == true),
                commentary = commentary || (name?.contains("commentary", ignoreCase = true) == true),
                isText = isText,
                compression = compression,
                encrypted = encrypted,
                assTextField = assTextField(codecPrivate),
            )
        }
        return out
    }

    /** Index of Text in the block's fields: the [Events] Format line minus "Start, End" (which Matroska drops) plus ReadOrder. */
    private fun assTextField(codecPrivate: String?): Int {
        val format = codecPrivate?.lineSequence()
            ?.dropWhile { !it.trim().equals("[Events]", ignoreCase = true) }
            ?.firstOrNull { it.trim().startsWith("Format:", ignoreCase = true) }
            ?: return 8
        val names = format.substringAfter(':').split(',').map { it.trim().lowercase() }
        val kept = names.filter { it != "start" && it != "end" }
        val idx = kept.indexOf("text")
        return if (idx >= 0) idx + 1 else 8
    }

    private fun parseSeekHead(bytes: ByteArray, seekHead: El): List<Pair<Long, Long>> {
        val out = mutableListOf<Pair<Long, Long>>()
        forEachChild(bytes, seekHead) { seek ->
            if (seek.id != ID_SEEK) return@forEachChild
            var id: Long? = null
            var pos: Long? = null
            forEachChild(bytes, seek) { f ->
                when (f.id) {
                    ID_SEEK_ID -> id = readUInt(bytes, f)
                    ID_SEEK_POSITION -> pos = readUInt(bytes, f)
                }
            }
            if (id != null && pos != null) out += id!! to pos!!
        }
        return out
    }

    private fun parseTimestampScale(info: ByteArray): Long? {
        val root = element(info, 0, info.size) ?: return null
        var scale: Long? = null
        forEachChild(info, root) { if (it.id == ID_TIMESTAMP_SCALE) scale = readUInt(info, it) }
        return scale?.takeIf { it > 0 }
    }

    // ---- range reads --------------------------------------------------------------------------------------------

    private val statsLock = Mutex()

    private suspend fun fetch(start: Long, length: Int): ByteArray? {
        val data = source.read(start, length)
        statsLock.withLock {
            requests++
            if (data != null) bytes += data.size
        }
        return data
    }

    /** The element at [pos] as its own byte array (from the head when it is there, else read on its own). */
    private suspend fun elementBytes(head: ByteArray, pos: Long, id: Long, max: Int): ByteArray? {
        if (pos + 12 < head.size) {
            val el = element(head, pos.toInt(), Int.MAX_VALUE)
            if (el != null && el.id == id && el.end <= head.size) return head.copyOfRange(el.start, el.end)
        }
        return fetchElement(pos, id, max)
    }

    private suspend fun fetchElement(pos: Long, id: Long, max: Int): ByteArray? {
        val first = fetch(pos, minOf(max, FIRST_ELEMENT_READ)) ?: return null
        val el = element(first, 0, Int.MAX_VALUE) ?: return null
        if (el.id != id || el.size < 0) return null
        val total = el.end
        if (total > max) return null
        if (total <= first.size) return first.copyOf(total)
        val rest = fetch(pos + first.size, total - first.size) ?: return null
        val all = first + rest
        return if (all.size >= total) all.copyOf(total) else null
    }

    // ---- EBML ---------------------------------------------------------------------------------------------------

    private class El(val id: Long, val start: Int, val dataStart: Int, val size: Long) {
        val end: Int get() = if (size < 0) Int.MAX_VALUE else (dataStart + size).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun element(bytes: ByteArray, offset: Int, limit: Int, allowUnknownSize: Boolean = false): El? {
        if (offset < 0 || offset >= bytes.size) return null
        val (id, idLen) = readId(bytes, offset) ?: return null
        val sizeAt = offset + idLen
        if (sizeAt >= bytes.size) return null
        val first = bytes[sizeAt].toInt() and 0xFF
        val sizeLen = vintLength(first) ?: return null
        if (sizeAt + sizeLen > bytes.size) return null
        val (size, _) = readVint(bytes, sizeAt, stripMarker = true) ?: return null
        val unknown = size == (1L shl (7 * sizeLen)) - 1
        if (unknown && !allowUnknownSize) return null
        val el = El(id, offset, sizeAt + sizeLen, if (unknown) -1 else size)
        if (!unknown && el.dataStart + size > limit.toLong() && limit != Int.MAX_VALUE) return null
        return el
    }

    private inline fun forEachChild(bytes: ByteArray, parent: El, block: (El) -> Unit) {
        var off = parent.dataStart
        val end = minOf(parent.end, bytes.size)
        while (off < end) {
            val child = element(bytes, off, end) ?: return
            block(child)
            if (child.end <= off) return
            off = child.end
        }
    }

    private fun readId(bytes: ByteArray, offset: Int): Pair<Long, Int>? {
        if (offset >= bytes.size) return null
        val len = vintLength(bytes[offset].toInt() and 0xFF)?.takeIf { it <= 4 } ?: return null
        if (offset + len > bytes.size) return null
        var v = 0L
        for (i in 0 until len) v = (v shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return v to len
    }

    private fun readVint(bytes: ByteArray, offset: Int, stripMarker: Boolean): Pair<Long, Int>? {
        if (offset >= bytes.size) return null
        val first = bytes[offset].toInt() and 0xFF
        val len = vintLength(first) ?: return null
        if (offset + len > bytes.size) return null
        var v = if (stripMarker) (first and (0xFF shr len)).toLong() else first.toLong()
        for (i in 1 until len) v = (v shl 8) or (bytes[offset + i].toLong() and 0xFF)
        return v to len
    }

    private fun vintLength(first: Int): Int? {
        if (first == 0) return null
        var mask = 0x80
        var len = 1
        while (first and mask == 0) {
            mask = mask shr 1
            len++
        }
        return len
    }

    private fun readUInt(bytes: ByteArray, el: El): Long? {
        val n = el.size.toInt()
        if (n !in 0..8 || el.dataStart + n > bytes.size) return null
        var v = 0L
        for (i in 0 until n) v = (v shl 8) or (bytes[el.dataStart + i].toLong() and 0xFF)
        return v
    }

    private fun readString(bytes: ByteArray, el: El): String =
        bytes.copyOfRange(el.dataStart, minOf(el.end, bytes.size)).decodeToString().trimEnd('\u0000').trim()

    private fun ticksToMs(ticks: Long, scaleNs: Long): Long = ticks * scaleNs / 1_000_000L

    companion object {
        private const val HEAD_BYTES = 512 * 1024
        private const val FIRST_ELEMENT_READ = 256 * 1024
        private const val MAX_SEEK_HEAD = 2 * 1024 * 1024
        private const val MAX_INFO = 512 * 1024
        private const val MAX_TRACKS = 4 * 1024 * 1024
        private const val MAX_CUES = 16 * 1024 * 1024
        private const val BLOCK_WINDOW = 2_048
        private const val MERGE_GAP = 24 * 1024L
        private const val MAX_WINDOW = 256 * 1024L
        private const val MAX_REQUESTS = 6_000
        // Gentle on debrid hosts: the player itself holds connections to the same file.
        private const val PARALLEL = 3
        private const val MIN_CUES = 20
        private const val DEFAULT_DURATION_MS = 4_000L
        private const val DEFAULT_SCALE_NS = 1_000_000L
        private const val TRACK_TYPE_SUBTITLE = 17L
        // mkvmerge writes cluster sizes as 8-byte numbers far more often than not; others are tried after it.
        private val HEADER_LEN_ORDER = intArrayOf(8, 4, 3, 2, 1, 5, 6, 7)
        private val NON_DIALOGUE_STYLE = Regex("""sign|song|karaoke|kfx|^op\b|^ed\b|opening|ending|title|note""", RegexOption.IGNORE_CASE)

        private const val ID_EBML = 0x1A45DFA3L
        private const val ID_SEGMENT = 0x18538067L
        private const val ID_SEEK_HEAD = 0x114D9B74L
        private const val ID_SEEK = 0x4DBBL
        private const val ID_SEEK_ID = 0x53ABL
        private const val ID_SEEK_POSITION = 0x53ACL
        private const val ID_INFO = 0x1549A966L
        private const val ID_TIMESTAMP_SCALE = 0x2AD7B1L
        private const val ID_TRACKS = 0x1654AE6BL
        private const val ID_TRACK_ENTRY = 0xAEL
        private const val ID_TRACK_NUMBER = 0xD7L
        private const val ID_TRACK_TYPE = 0x83L
        private const val ID_CODEC_ID = 0x86L
        private const val ID_CODEC_PRIVATE = 0x63A2L
        private const val ID_LANGUAGE = 0x22B59CL
        private const val ID_LANGUAGE_IETF = 0x22B59DL
        private const val ID_NAME = 0x536EL
        private const val ID_FLAG_FORCED = 0x55AAL
        private const val ID_FLAG_HEARING_IMPAIRED = 0x55ABL
        private const val ID_FLAG_COMMENTARY = 0x55AFL
        private const val ID_CONTENT_ENCODINGS = 0x6D80L
        private const val ID_CONTENT_ENCODING = 0x6240L
        private const val ID_CONTENT_COMPRESSION = 0x5034L
        private const val ID_CONTENT_COMP_ALGO = 0x4254L
        private const val ID_CONTENT_COMP_SETTINGS = 0x4255L
        private const val ID_CONTENT_ENCRYPTION = 0x5035L
        private const val ID_CUES = 0x1C53BB6BL
        private const val ID_CUE_POINT = 0xBBL
        private const val ID_CUE_TIME = 0xB3L
        private const val ID_CUE_TRACK_POSITIONS = 0xB7L
        private const val ID_CUE_TRACK = 0xF7L
        private const val ID_CUE_CLUSTER_POSITION = 0xF1L
        private const val ID_CUE_RELATIVE_POSITION = 0xF0L
        private const val ID_CUE_DURATION = 0xB2L
        private const val ID_CLUSTER = 0x1F43B675L
        private const val ID_SIMPLE_BLOCK = 0xA3L
        private const val ID_BLOCK_GROUP = 0xA0L
        private const val ID_BLOCK = 0xA1L
        private const val ID_BLOCK_DURATION = 0x9BL

        /** Lines as SRT text. */
        fun toSrt(cues: List<Cue>): String = buildString {
            cues.forEachIndexed { i, c ->
                append(i + 1).append('\n')
                append(srtTime(c.startMs)).append(" --> ").append(srtTime(c.endMs)).append('\n')
                append(c.text).append("\n\n")
            }
        }

        private fun srtTime(ms: Long): String {
            val h = ms / 3_600_000
            val m = ms / 60_000 % 60
            val s = ms / 1_000 % 60
            val r = ms % 1_000
            return "${pad(h, 2)}:${pad(m, 2)}:${pad(s, 2)},${pad(r, 3)}"
        }

        private fun pad(v: Long, n: Int) = v.toString().padStart(n, '0')
    }
}
