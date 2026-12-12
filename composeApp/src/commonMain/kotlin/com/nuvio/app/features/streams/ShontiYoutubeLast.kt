package com.nuvio.app.features.streams

/**
 * Owner rule: YouTube results are always the last sources. Since 2026-12-12 they come from Shonti Data
 * (one copy per user instead of one per AIOStreams install), and add-on groups follow install order,
 * where Data is first. So YouTube streams go last inside their add-on, and an add-on holding only
 * YouTube goes after every other add-on. Same list back when nothing moves.
 */
internal object ShontiYoutubeLast {
    private val YOUTUBE_LINK = Regex("^https?://(?:www\\.|m\\.)?(?:youtube\\.com|youtu\\.be)/", RegexOption.IGNORE_CASE)

    fun isYoutube(stream: StreamItem): Boolean {
        if (!stream.ytId.isNullOrBlank()) return true
        if (stream.externalUrl?.let { YOUTUBE_LINK.containsMatchIn(it) } == true) return true
        return stream.behaviorHints.bingeGroup?.startsWith("shonti-youtube") == true
    }

    fun pinLast(streams: List<StreamItem>): List<StreamItem> {
        if (streams.size < 2) return streams
        val (yt, rest) = streams.partition(::isYoutube)
        if (yt.isEmpty() || rest.isEmpty()) return streams
        val out = rest + yt
        return if (out == streams) streams else out
    }

    fun pinLastGroups(groups: List<AddonStreamGroup>): List<AddonStreamGroup> {
        if (groups.isEmpty()) return groups
        val inner = groups.map { g ->
            val s = pinLast(g.streams)
            if (s === g.streams) g else g.copy(streams = s)
        }
        val (ytOnly, others) = inner.partition { g -> g.streams.isNotEmpty() && g.streams.all(::isYoutube) }
        val out = if (ytOnly.isNotEmpty() && others.isNotEmpty()) others + ytOnly else inner
        return if (out == groups) groups else out
    }
}
