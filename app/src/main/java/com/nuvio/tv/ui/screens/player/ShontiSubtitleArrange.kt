package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle

/**
 * ShontiNuvio (owner 2026-12-18, living-room test): the same Hebrew subtitles came from several add-ons (Shonti Data,
 * Shonti Debrid, ...), so the list showed each one 3-4 times (37 rows for 9 subtitles), and the first one in the list
 * was picked even when another matched the playing file better (a BluRay sub over a WEB-DL one with 55%).
 *
 * - One row per subtitle: same language + same label (without the match percentage) + same format; the copy with the
 *   higher match percentage stays. Subtitles of the stream itself and unlabelled ones are kept as they are.
 * - Order inside each language: higher match percentage first, then the subtitle whose release type (WEB-DL, BluRay,
 *   ...) and release group match the playing file; otherwise the add-ons' order is kept.
 */
internal object ShontiSubtitleArrange {
    private val SOURCES = listOf(
        "web" to Regex("""(?i)web[ ._-]?(?:dl|rip)?\b|\bweb\b|\bamzn\b|\bnf\b|\bdsnp\b|\batvp\b"""),
        "bluray" to Regex("""(?i)blu[ ._-]?ray|\bbd[ ._-]?rip\b|\bbr[ ._-]?rip\b|\bbdremux\b|\bremux\b"""),
        "hdtv" to Regex("""(?i)\bhdtv\b"""),
        "dvd" to Regex("""(?i)\bdvd[ ._-]?rip\b|\bdvd\b"""),
        "cam" to Regex("""(?i)\b(?:cam|hdcam|telesync|ts|hdts)\b"""),
    )
    private val GROUP = Regex("""-([A-Za-z0-9]{2,})(?:\.[A-Za-z0-9]{2,4})?$""")

    fun arrange(subtitles: List<Subtitle>, playingFile: String?): List<Subtitle> {
        if (subtitles.size < 2) return subtitles
        val deduped = dedupe(subtitles)
        val file = playingFile?.takeIf { it.isNotBlank() }
        val fileSource = file?.let(::sourceOf)
        val fileGroup = file?.let(::groupOf)
        return deduped.withIndex()
            .sortedWith(
                compareBy<IndexedValue<Subtitle>> { languageRank(deduped, it.value) }
                    .thenByDescending { ShontiSubtitleMatch.percent(it.value.label) ?: -1 }
                    .thenByDescending { releaseScore(it.value, fileSource, fileGroup) }
                    .thenBy { it.index },
            )
            .map { it.value }
    }

    /** Languages keep the order in which they first appear; only the subtitles inside a language move. */
    private fun languageRank(all: List<Subtitle>, subtitle: Subtitle): Int {
        val key = languageKey(subtitle)
        return all.indexOfFirst { languageKey(it) == key }
    }

    private fun languageKey(subtitle: Subtitle): String =
        PlayerSubtitleUtils.normalizeLanguageCode(subtitle.lang)

    private fun dedupe(subtitles: List<Subtitle>): List<Subtitle> {
        val best = LinkedHashMap<String, Subtitle>()
        subtitles.forEach { subtitle ->
            val key = dedupeKey(subtitle)
            val kept = best[key]
            if (kept == null) {
                best[key] = subtitle
            } else if ((ShontiSubtitleMatch.percent(subtitle.label) ?: -1) > (ShontiSubtitleMatch.percent(kept.label) ?: -1)) {
                best[key] = subtitle
            }
        }
        return best.values.toList()
    }

    private fun dedupeKey(subtitle: Subtitle): String {
        val label = subtitle.label?.takeIf { it.isNotBlank() }
        if (subtitle.isStreamProvided || label == null) return "url:" + subtitle.url
        val name = ShontiSubtitleMatch.withoutPercent(label).lowercase().replace(Regex("""\s+"""), " ").trim()
        return listOf(languageKey(subtitle), name, formatOf(subtitle)).joinToString("|")
    }

    private fun formatOf(subtitle: Subtitle): String {
        val path = subtitle.url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".ass") || path.endsWith(".ssa") || subtitle.label?.contains("ASS", ignoreCase = false) == true -> "ass"
            path.endsWith(".vtt") -> "vtt"
            else -> "srt"
        }
    }

    private fun releaseText(subtitle: Subtitle): String = listOfNotNull(subtitle.label, subtitle.id).joinToString(" ")

    private fun releaseScore(subtitle: Subtitle, fileSource: String?, fileGroup: String?): Int {
        if (fileSource == null && fileGroup == null) return 0
        val text = releaseText(subtitle)
        var score = 0
        val source = sourceOf(text)
        if (fileSource != null && source != null) score += if (source == fileSource) 2 else -1
        if (fileGroup != null && text.contains(fileGroup, ignoreCase = true)) score += 1
        return score
    }

    internal fun sourceOf(text: String): String? = SOURCES.firstOrNull { it.second.containsMatchIn(text) }?.first

    private fun groupOf(file: String): String? =
        GROUP.find(file.substringAfterLast('/').trim())?.groupValues?.get(1)?.takeUnless { it.equals("mkv", true) || it.equals("mp4", true) }
}
