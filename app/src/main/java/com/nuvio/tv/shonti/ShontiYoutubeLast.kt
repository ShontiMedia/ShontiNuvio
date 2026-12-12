package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream

/**
 * Owner rule: YouTube results are always the last sources. Since 2026-12-12 they come from Shonti Data
 * (one copy per user instead of one per AIOStreams install), and Nuvio lists add-on groups in install
 * order, where Data is first. So: YouTube streams last inside their add-on, and an add-on that holds
 * only YouTube streams after every other add-on. Runs after every other ordering rule.
 */
object ShontiYoutubeLast {
    private val YOUTUBE_LINK = Regex("^https?://(?:www\\.|m\\.)?(?:youtube\\.com|youtu\\.be)/", RegexOption.IGNORE_CASE)

    fun isYoutube(stream: Stream): Boolean {
        if (!stream.ytId.isNullOrBlank()) return true
        if (stream.externalUrl?.let { YOUTUBE_LINK.containsMatchIn(it) } == true) return true
        return stream.behaviorHints?.bingeGroup?.startsWith("shonti-youtube") == true
    }

    fun pinLast(groups: List<AddonStreams>): List<AddonStreams> {
        if (groups.isEmpty()) return groups
        var changed = false
        val inner = groups.map { group ->
            val (yt, rest) = group.streams.partition(::isYoutube)
            if (yt.isEmpty() || rest.isEmpty()) {
                group
            } else {
                val reordered = rest + yt
                if (reordered != group.streams) changed = true
                group.copy(streams = reordered)
            }
        }
        val (ytOnly, others) = inner.partition { g -> g.streams.isNotEmpty() && g.streams.all(::isYoutube) }
        if (ytOnly.isNotEmpty() && others.isNotEmpty()) {
            val out = others + ytOnly
            if (out != inner) return out
        }
        return if (changed) inner else groups
    }
}
