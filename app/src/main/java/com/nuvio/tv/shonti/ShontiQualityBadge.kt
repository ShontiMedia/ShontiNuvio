package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge

/**
 * ShontiNuvio: a built-in quality badge (4K / FHD / HD / SD) read from the release name, shown even without an
 * imported badge pack. A source that already carries a quality badge keeps its own.
 */
object ShontiQualityBadge {
    private data class Tier(val label: String, val color: String, val pattern: Regex)

    private val TIERS = listOf(
        Tier("4K", "#B8860B", Regex("""(?i)(2160p|\b4k\b|\buhd\b|ultra[\s._-]?hd)""")),
        Tier("FHD", "#1F9D55", Regex("""(?i)(1080[pi]|\bfhd\b|full[\s._-]?hd)""")),
        Tier("HD", "#0E7490", Regex("""(?i)(720p|\bhd\b)""")),
        Tier("SD", "#6B7280", Regex("""(?i)(576p|480p|360p|\bsd\b|dvdrip|\bdvd\b)""")),
    )
    private val KNOWN = Regex("""(?i)^(4k|uhd|2160p|fhd|1080p|hd|720p|sd|480p)$""")

    fun qualityOf(stream: Stream): String? {
        val text = listOfNotNull(
            stream.name, stream.title, stream.description, stream.behaviorHints?.filename,
        ).joinToString(" ")
        return TIERS.firstOrNull { it.pattern.containsMatchIn(text) }?.label
    }

    fun apply(stream: Stream): Stream {
        if (stream.badges.any { KNOWN.matches(it.name.trim()) }) return stream
        val label = qualityOf(stream) ?: return stream
        val tier = TIERS.first { it.label == label }
        val badge = StreamBadge(name = label, tagColor = tier.color, tagStyle = "filled", textColor = "#FFFFFF")
        return stream.copy(badges = listOf(badge) + stream.badges)
    }
}
