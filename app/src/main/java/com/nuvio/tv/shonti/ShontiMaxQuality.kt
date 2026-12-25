package com.nuvio.tv.shonti

import android.content.Context
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream

/**
 * "איכות מקסימלית קודם" / "Max quality first" (owner 2026-12-18, off by default) for full home-cinema setups
 * (e.g. Shield Pro + 4K TV + eARC soundbar) that want the best file on top, not the one that fits the connection.
 *
 * Only cached debrid sources this device plays without trouble take part ([eligible]); they move to the top of
 * their add-on, ranked by (each step decides only when the earlier ones are equal):
 *  1. resolution: 4K, 1080p, 720p, lower
 *  2. source: REMUX, BluRay, WEB-DL, WEBRip, HDTV; CAM / TS / screener always last
 *  3. picture: Dolby Vision, HDR10+, HDR10, SDR
 *  4. sound: TrueHD Atmos / DTS:X, TrueHD / DTS-HD MA, DD+ Atmos, other
 *  5. IMAX
 *  6. bigger file
 * The single best one is also pinned first in the whole list ([pinBestFirst]). When on, the
 * "התאמת מקורות לחיבור" (connection fit) reordering is skipped. The release-dates card, the dubbed pick and the
 * last played source stay pinned above it by their own rules.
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

    private fun text(stream: Stream): String =
        listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints?.filename).joinToString(" ")

    fun rank(stream: Stream): Rank = rankText(text(stream), stream.behaviorHints?.videoSize)

    /** The rank of a release described by [text] (name, title, description, file name); [knownSize] in bytes if given. */
    fun rankText(text: String, knownSize: Long? = null): Rank {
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
        }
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

    /** Cached debrid, not the release card, not Telegram/YouTube, and plays fine here. */
    fun eligible(stream: Stream, fits: (Stream) -> Boolean): Boolean =
        !ShontiReleaseCard.isReleaseCard(stream) &&
            stream.ytId == null &&
            !ShontiSourceTiers.isTelegram(stream) &&
            ShontiSourceTiers.isCachedDebrid(stream) &&
            fits(stream)

    /** [streams] with the eligible ones first, best first; the rest keep their order after them. */
    fun sort(streams: List<Stream>, fits: (Stream) -> Boolean): List<Stream> {
        if (streams.size < 2) return streams
        val (top, rest) = streams.partition { eligible(it, fits) }
        if (top.isEmpty()) return streams
        val sorted = top.map { it to rank(it) }.sortedWith(compareBy(ORDER) { it.second }).map { it.first }
        val cards = rest.filter(ShontiReleaseCard::isReleaseCard)
        val out = cards + sorted + rest.filterNot(ShontiReleaseCard::isReleaseCard)
        return if (out == streams) streams else out
    }

    fun sortGroups(groups: List<AddonStreams>, fits: (Stream) -> Boolean): List<AddonStreams> =
        groups.map { g ->
            val s = sort(g.streams, fits)
            if (s === g.streams) g else g.copy(streams = s)
        }

    /** The best eligible file of the whole list moved to the top, below any release-dates cards. */
    fun pinBestFirst(streams: List<Stream>, fits: (Stream) -> Boolean): List<Stream> {
        // ORDER puts the best first, so the best is the "smallest".
        val best = streams.filter { eligible(it, fits) }.minWithOrNull(compareBy(ORDER) { rank(it) }) ?: return streams
        val index = streams.indexOf(best)
        val rest = streams.filterIndexed { i, _ -> i != index }
        val cards = rest.takeWhile(ShontiReleaseCard::isReleaseCard)
        if (index == cards.size) return streams
        return cards + best + rest.drop(cards.size)
    }

    // ---- settings ----

    private const val PREFS = "shonti_streams"
    private const val KEY = "max_quality_first"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }
}
