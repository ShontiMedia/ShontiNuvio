package com.nuvio.app.shonti

import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.features.streams.CachedStreamLink
import com.nuvio.app.features.streams.ShontiReleaseCard
import com.nuvio.app.features.streams.StreamItem

/** The source last played for the title on the sources screen, or null. */
internal val LocalLastPlayedLink = staticCompositionLocalOf<CachedStreamLink?> { null }

/**
 * Owner request (2026-12-18): the source last played for this movie or episode is marked
 * "הופעל לאחרונה" and shown first in the sources list (after the "מתי יגיע לרשת?" card), so going
 * back to a title is one tap on the same source. Uses the link kept for Reuse Last Link, which is
 * now saved whether or not that auto-play setting is on, read with a 30-day age.
 */
internal object ShontiLastPlayed {
    const val MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L

    /** The stream that is the last played source; the strongest match over the whole list wins. */
    fun find(streams: List<StreamItem>, last: CachedStreamLink?): StreamItem? {
        if (last == null || streams.isEmpty()) return null
        for (level in 0..3) {
            streams.firstOrNull { candidate(it) && matches(it, last, level) }?.let { return it }
        }
        return null
    }

    /** [streams] with the last played source moved up, below any release-dates cards. */
    fun pinFirst(streams: List<StreamItem>, last: CachedStreamLink?): List<StreamItem> {
        val target = find(streams, last) ?: return streams
        val rest = streams.filter { it !== target }
        val cards = rest.takeWhile(ShontiReleaseCard::isReleaseCard)
        if (streams.indexOf(target) == cards.size) return streams
        return cards + target + rest.drop(cards.size)
    }

    private fun candidate(stream: StreamItem): Boolean = !ShontiReleaseCard.isReleaseCard(stream)

    private fun matches(stream: StreamItem, last: CachedStreamLink, level: Int): Boolean = when (level) {
        0 -> last.url.isNotBlank() && stream.playableDirectUrl == last.url
        1 -> {
            val hash = last.infoHash?.takeIf { it.isNotBlank() }
            val streamHash = stream.p2pInfoHash
            hash != null && streamHash != null && hash.equals(streamHash, ignoreCase = true) &&
                (last.fileIdx == null || stream.p2pFileIdx == null || last.fileIdx == stream.p2pFileIdx)
        }
        2 -> {
            val file = last.filename?.trim()?.takeIf { it.isNotEmpty() }
            val streamFile = stream.behaviorHints.filename?.trim()
            file != null && !streamFile.isNullOrEmpty() && file.equals(streamFile, ignoreCase = true) &&
                stream.addonId == last.addonId
        }
        else -> stream.addonId == last.addonId && last.streamName.isNotBlank() &&
            stream.streamLabel == last.streamName &&
            !last.streamDescription.isNullOrBlank() && stream.streamSubtitle == last.streamDescription
    }
}
