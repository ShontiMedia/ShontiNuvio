package com.nuvio.app.shonti

import com.nuvio.app.features.streams.StreamDebridCacheState
import com.nuvio.app.features.streams.StreamItem

/**
 * Owner rule (2026-12-12): when a source fails and the app moves to the next one, a cached debrid
 * source always comes first, Telegram only when nothing else is left. Same tiers as the TV app.
 *
 * Tier 0: cached debrid (built-in debrid that is cached, or an add-on row our AIOStreams formatter
 * marks "🏆 מאוחסן" / ⚡ / a debrid short name such as "RD •").
 * Tier 1: everything else that is not Telegram (free sources, uncached debrid "⏳ ממתין").
 * Tier 2: Telegram (the in-app Telegram source, StreamGram and other Telegram add-ons).
 */
object ShontiSourceTiers {
    private val debridMarker = Regex(
        "(^|[\\s•|\\[(])(RD|AD|TB|PM|DL|ED|OC|PKP|EN|RD\\+|AD\\+|TB\\+|PM\\+)([\\s•|\\])⚡+]|$)"
    )
    private val debridNames = Regex("(?i)real-?debrid|all-?debrid|torbox|premiumize|debrid-?link|easydebrid|offcloud")

    fun tier(stream: StreamItem): Int = when {
        isTelegram(stream) -> 2
        isCachedDebrid(stream) -> 0
        else -> 1
    }

    /** [streams] split into the three tiers, each in its original order. */
    fun split(streams: List<StreamItem>): List<List<StreamItem>> {
        val tiers = List(3) { mutableListOf<StreamItem>() }
        streams.forEach { tiers[tier(it)] += it }
        return tiers
    }

    fun isTelegram(stream: StreamItem): Boolean {
        val addon = stream.addonName
        if (addon.contains("telegram", ignoreCase = true) || addon.contains("streamgram", ignoreCase = true)) return true
        val name = stream.name.orEmpty()
        return name.equals("Telegram", ignoreCase = true) || name.contains("StreamGram", ignoreCase = true)
    }

    fun isCachedDebrid(stream: StreamItem): Boolean {
        stream.debridCacheStatus?.let { status ->
            if (status.state == StreamDebridCacheState.CACHED) return true
            if (status.state == StreamDebridCacheState.NOT_CACHED) return false
        }
        if (stream.isDirectDebridStream) return true
        val text = stream.name.orEmpty() + "\n" + stream.description.orEmpty() + "\n" + stream.title.orEmpty()
        if (text.contains("⏳")) return false // our formatter: debrid, not cached yet
        if (text.contains("🏆") || text.contains("מאוחסן") || text.contains("⚡")) return true
        return debridMarker.containsMatchIn(text) || debridNames.containsMatchIn(text)
    }
}
