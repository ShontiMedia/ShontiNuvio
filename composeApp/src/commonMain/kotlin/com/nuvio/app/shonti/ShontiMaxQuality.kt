package com.nuvio.app.shonti

import com.nuvio.app.features.streams.StreamItem

/**
 * "איכות מקסימלית קודם" / "Max quality first" (owner 2026-12-18, off by default), same order as the TV app.
 * For full home-cinema setups that want the best file first instead of the one that fits the connection.
 *
 * Only cached debrid sources this device plays smoothly move up (the check lives in SmartStreamRanking), ranked by
 * (each step decides only when the earlier ones are equal):
 *  1. resolution: 4K, 1080p, 720p, lower
 *  2. source: REMUX, BluRay, WEB-DL, WEBRip, HDTV; CAM / TS / screener always last
 *  3. picture: Dolby Vision, HDR10+, HDR10, SDR (only formats the screen shows count)
 *  4. sound: TrueHD Atmos / DTS:X, TrueHD / DTS-HD MA, DD+ Atmos, other
 *  5. IMAX
 *  6. bigger file
 */
object ShontiMaxQuality {

    data class Rank(
        val resolution: Int,
        val source: Int,
        val picture: Int,
        val audio: Int,
        val imax: Int,
        val sizeBytes: Long,
    )

    /** Best first. */
    val ORDER: Comparator<Rank> = compareByDescending<Rank> { it.resolution }
        .thenByDescending { it.source }
        .thenByDescending { it.picture }
        .thenByDescending { it.audio }
        .thenByDescending { it.imax }
        .thenByDescending { it.sizeBytes }

    private val R2160 = Regex("""(?i)2160p""")
    // A 1080p file ripped from a 4K disc is named "1080p.UHD.BluRay": these words count only when no size is written.
    private val WORD_4K = Regex("""(?i)(\b4k\b|\buhd\b)""")
    private val R1080 = Regex("""(?i)1080[pi]""")
    private val R720 = Regex("""(?i)720p""")
    private val R480 = Regex("""(?i)(480p|576p|360p|\bsd\b)""")

    private val CAM = Regex("""(?i)(\bcam(rip)?\b|\bhd-?cam\b|\bhd-?ts\b|\btelesync\b|\bts(rip)?\b|\btc\b|telecine|\bscr\b|screener|\bdvdscr\b)""")
    private val REMUX = Regex("""(?i)(remux|\bbdmv\b|\bcomplete[\s._-]?(uhd[\s._-]?)?blu-?ray\b|\bbd(25|50|66|100)\b)""")
    private val BLURAY = Regex("""(?i)(blu-?ray|\bbd-?rip\b|\bbrrip\b|\bbdrip\b|\buhd[\s._-]?bd\b)""")
    private val WEBDL = Regex("""(?i)(web[\s._-]?dl|\bweb\b(?![\s._-]?rip))""")
    private val WEBRIP = Regex("""(?i)web[\s._-]?rip""")
    private val HDTV = Regex("""(?i)(hdtv|\bpdtv\b|\bdvd(rip)?\b)""")

    private val DV = Regex("""(?i)(\bdv\b|\bdovi\b|dolby[\s._-]?vision)""")
    private val HDR10_PLUS = Regex("""(?i)hdr[\s._-]?10(\+|plus)""")
    private val HDR = Regex("""(?i)\bhdr(10)?\b""")

    private val ATMOS = Regex("""(?i)atmos""")
    private val TRUEHD = Regex("""(?i)true[\s._-]?hd""")
    private val DTSX = Regex("""(?i)dts[\s._-]?:?x\b""")
    private val DTSHD = Regex("""(?i)dts[\s._-]?hd([\s._-]?ma)?|\bdts[\s._-]?ma\b""")
    private val LOSSY = Regex("""(?i)(ddp|dd\+|e-?ac-?3|\bdd[\s._]?5|\bac-?3\b|\bdts\b|\bflac\b|\blpcm\b|\bpcm\b)""")

    private val IMAX = Regex("""(?i)\bimax\b""")
    private val SIZE = Regex("""(?i)(\d+(?:[.,]\d+)?)\s*(TB|GB|MB|GiB|MiB|TiB)\b""")

    fun text(stream: StreamItem): String =
        listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints.filename).joinToString(" ")

    /** [showsPicture] false when the screen can't show that HDR format (then it doesn't count). */
    fun rank(stream: StreamItem, knownSize: Long?, showsPicture: (Int) -> Boolean = { true }): Rank =
        rankText(text(stream), knownSize, showsPicture)

    fun rankText(text: String, knownSize: Long? = null, showsPicture: (Int) -> Boolean = { true }): Rank {
        val resolution = when {
            R2160.containsMatchIn(text) -> 4
            R1080.containsMatchIn(text) -> 3
            R720.containsMatchIn(text) -> 2
            WORD_4K.containsMatchIn(text) -> 4
            R480.containsMatchIn(text) -> 1
            else -> 0
        }
        val source = when {
            CAM.containsMatchIn(text) -> -1
            REMUX.containsMatchIn(text) -> 5
            BLURAY.containsMatchIn(text) -> 4
            WEBRIP.containsMatchIn(text) -> 2
            WEBDL.containsMatchIn(text) -> 3
            HDTV.containsMatchIn(text) -> 1
            else -> 0
        }
        val picture = when {
            DV.containsMatchIn(text) -> 3
            HDR10_PLUS.containsMatchIn(text) -> 2
            HDR.containsMatchIn(text) -> 1
            else -> 0
        }.let { if (it > 0 && !showsPicture(it)) 0 else it }
        val atmos = ATMOS.containsMatchIn(text)
        val truehd = TRUEHD.containsMatchIn(text)
        val audio = when {
            (truehd && atmos) || DTSX.containsMatchIn(text) -> 4
            truehd || DTSHD.containsMatchIn(text) -> 3
            atmos -> 2
            LOSSY.containsMatchIn(text) -> 1
            else -> 0
        }
        val imax = if (IMAX.containsMatchIn(text)) 1 else 0
        return Rank(resolution, source, picture, audio, imax, knownSize?.takeIf { it > 0 } ?: sizeFromText(text))
    }

    /** Largest size written in the text ("📦 90.5 GB"); 0 when none. */
    fun sizeFromText(text: String): Long =
        SIZE.findAll(text).maxOfOrNull { m ->
            val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: 0.0
            val mult = when (m.groupValues[2].uppercase()) {
                "TB", "TIB" -> 1024.0 * 1024 * 1024 * 1024
                "GB", "GIB" -> 1024.0 * 1024 * 1024
                else -> 1024.0 * 1024
            }
            (n * mult).toLong()
        } ?: 0L
}
