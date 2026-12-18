package com.nuvio.tv.shonti

import com.nuvio.tv.data.local.CachedStreamLink
import com.nuvio.tv.domain.model.Stream

/**
 * Owner request (2026-12-18): the source last played for this movie or episode is marked
 * "הופעל לאחרונה" and shown first in the sources list (right after the "מתי יגיע לרשת?" card,
 * which stays first by owner rule), so going back to a title is one press on the same source.
 *
 * Uses the per-profile link the app already keeps for "Reuse last link"
 * ([com.nuvio.tv.data.local.StreamLinkCacheDataStore]); it is read with a long age here, so the
 * mark works whether or not that auto-play setting is on.
 */
object ShontiLastPlayed {
    /** How long a played source is remembered for its title. */
    const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L

    /**
     * Index of the stream that is the last played source, or -1. The strongest match wins over
     * the whole list (same link, then same torrent file, then same file name, then same card
     * text from the same add-on), so a weaker look-alike higher up is not marked instead.
     */
    fun indexOf(streams: List<Stream>, last: CachedStreamLink?): Int {
        if (last == null || streams.isEmpty()) return -1
        for (level in 0..3) {
            val index = streams.indexOfFirst { stream -> candidate(stream) && matches(stream, last, level) }
            if (index >= 0) return index
        }
        return -1
    }

    /** [streams] with the last played source moved up, below any release-dates cards. */
    fun pinFirst(streams: List<Stream>, last: CachedStreamLink?): List<Stream> {
        val index = indexOf(streams, last)
        if (index < 0) return streams
        val target = streams[index]
        val rest = streams.filterIndexed { i, _ -> i != index }
        val cards = rest.takeWhile(ShontiReleaseCard::isReleaseCard)
        if (index == cards.size) return streams
        return cards + target + rest.drop(cards.size)
    }

    private fun candidate(stream: Stream): Boolean =
        !ShontiReleaseCard.isReleaseCard(stream) && !stream.isExternal()

    private fun matches(stream: Stream, last: CachedStreamLink, level: Int): Boolean = when (level) {
        0 -> last.url.isNotBlank() && stream.getStreamUrl() == last.url
        1 -> {
            val hash = last.infoHash?.takeIf { it.isNotBlank() }
            val streamHash = stream.getEffectiveInfoHash()
            hash != null && streamHash != null && hash.equals(streamHash, ignoreCase = true) &&
                (last.fileIdx == null || stream.getEffectiveFileIdx() == null || last.fileIdx == stream.getEffectiveFileIdx())
        }
        2 -> {
            val file = last.filename?.trim()?.takeIf { it.isNotEmpty() }
            val streamFile = (stream.behaviorHints?.filename ?: stream.clientResolve?.filename)?.trim()
            file != null && !streamFile.isNullOrEmpty() && file.equals(streamFile, ignoreCase = true) &&
                sameAddon(stream, last)
        }
        else -> last.addonName != null && sameAddon(stream, last) &&
            last.streamName.isNotBlank() && (stream.name ?: stream.addonName) == last.streamName &&
            !last.streamDescription.isNullOrBlank() && stream.description == last.streamDescription
    }

    private fun sameAddon(stream: Stream, last: CachedStreamLink): Boolean =
        last.addonName == null || stream.addonName == last.addonName
}
