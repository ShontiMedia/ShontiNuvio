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
 * Tier 2: Telegram (the in-app Telegram source, StreamGram, Stremiogram and other Telegram add-ons).
 *
 * Owner rule (2026-12-13) for the "Best match" sort and "Play best for this device": see [bestMatchTier].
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

    /**
     * "Best match" order (owner rule 2026-12-13, replaces 2026-12-12): 0 cached debrid, 1 free (and uncached debrid "⏳"),
     * 2 our in-app Telegram, 3 any other Telegram add-on (Stremiogram, StreamGram, ...). YouTube is pinned last by ShontiYoutubeLast.
     * Owner rule 2026-12-18: ONE Hebrew-dubbed Telegram file (the best for this device) is put above all of these by
     * SmartStreamRanking (Best match, Play best, auto-play); the other Telegram files keep their place at the end.
     */
    fun bestMatchTier(stream: StreamItem): Int = when {
        // Owner 2026-12-20: "ערוצי ישראל" (the channel's own site, right episode) comes before everything, Telegram included.
        isIlVod(stream) -> -1
        isInAppTelegram(stream) -> 2
        isTelegram(stream) -> 3
        isCachedDebrid(stream) -> 0
        else -> 1
    }

    /**
     * Owner 2026-12-19: inside cached debrid, our debrid add-on (Shonti Debrid) first, then files another add-on
     * (Shonti Data, Anime Data) only turned into debrid through the app's own debrid ("TB Instant").
     */
    fun inAppDebridLast(stream: StreamItem): Int = if (bestMatchTier(stream) == 0 && isInAppDebrid(stream)) 1 else 0

    /** A file the app's own debrid (Settings > Debrid) checked or resolved; our debrid add-on's links have neither flag. */
    fun isInAppDebrid(stream: StreamItem): Boolean = stream.debridCacheStatus != null || stream.isDirectDebridStream

    /** A Telegram source (ours, Stremiogram, StreamGram, ...) whose file name / caption / label says Hebrew dub. */
    fun isDubbedTelegram(stream: StreamItem): Boolean {
        if (!isTelegram(stream)) return false
        val text = listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints.filename).joinToString(" ")
        return com.nuvio.app.features.telegram.TelegramSearchMatcher.isDubbed(text, "")
    }

    /** A "ערוצי ישראל" link from the channel's own site (not its YouTube copy, which stays last). */
    fun isIlVod(stream: StreamItem): Boolean =
        stream.ytId == null && (
            stream.addonName.equals(IL_VOD_NAME, ignoreCase = true) || stream.name?.startsWith(IL_VOD_NAME + "\n") == true
            )

    private const val IL_VOD_NAME = "ערוצי ישראל"

    fun isInAppTelegram(stream: StreamItem): Boolean =
        stream.addonId == com.nuvio.app.features.telegram.TelegramStreams.SOURCE_ID

    fun isTelegram(stream: StreamItem): Boolean {
        val addon = stream.addonName
        if (telegramNames.containsMatchIn(addon)) return true
        val name = stream.name.orEmpty()
        return name.equals("Telegram", ignoreCase = true) || telegramNames.containsMatchIn(name)
    }

    /** The same by the add-on's name alone, for the source that is playing. */
    fun isTelegramName(addonName: String): Boolean = telegramNames.containsMatchIn(addonName)

    /** "Stremiogram" is spelled without "telegram"/"streamgram", so it needs its own name. */
    private val telegramNames = Regex("(?i)telegram|streamgram|stremiogram|stremio-?gram")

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
