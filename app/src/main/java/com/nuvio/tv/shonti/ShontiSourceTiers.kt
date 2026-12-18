package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState

/**
 * Owner rule (2026-12-12): when a source fails and the app moves to the next one, a cached debrid
 * source always comes first, Telegram only when nothing else is left.
 *
 * Tier 0: cached debrid (built-in debrid that is cached, or an add-on row our AIOStreams formatter
 * marks "🏆 מאוחסן" / ⚡ / a debrid short name such as "RD •").
 * Tier 1: everything else that is not Telegram (free sources, uncached debrid "⏳ ממתין").
 * Tier 2: Telegram (our in-app Telegram source, StreamGram, Stremiogram and other Telegram add-ons).
 *
 * Owner rule (2026-12-13) for the order of the sources list: see [bestMatchTier] / [orderGroups].
 */
object ShontiSourceTiers {
    private val debridMarker = Regex(
        "(^|[\\s•|\\[(])(RD|AD|TB|PM|DL|ED|OC|PKP|EN|RD\\+|AD\\+|TB\\+|PM\\+)([\\s•|\\])⚡+]|$)"
    )
    private val debridNames = Regex("(?i)real-?debrid|all-?debrid|torbox|premiumize|debrid-?link|easydebrid|offcloud")

    fun tier(stream: Stream): Int = when {
        isTelegram(stream) -> 2
        isCachedDebrid(stream) -> 0
        else -> 1
    }

    /** [streams] split into the three tiers, each in its original order. */
    fun split(streams: List<Stream>): List<List<Stream>> {
        val tiers = List(3) { mutableListOf<Stream>() }
        streams.forEach { tiers[tier(it)] += it }
        return tiers
    }

    /**
     * Sources list order, same as the phone's "Best match" (owner rule 2026-12-13, replaces 2026-12-12):
     * 0 cached debrid, 1 free (and uncached debrid "⏳"), 2 our in-app Telegram,
     * 3 any other Telegram add-on (Stremiogram, StreamGram, ...). YouTube is pinned last by [ShontiYoutubeLast].
     * Owner rule 2026-12-18: a Hebrew-dubbed Telegram file (any Telegram source) comes before all of them (-1);
     * only the "מתי יגיע לרשת?" card stays above it.
     */
    fun bestMatchTier(stream: Stream): Int = when {
        isDubbedTelegram(stream) -> -1
        isInAppTelegram(stream) -> 2
        isTelegram(stream) -> 3
        isCachedDebrid(stream) -> 0
        else -> 1
    }

    /**
     * Add-on groups ordered by their best stream's [bestMatchTier]; groups in the same tier keep their order.
     * The "מתי יגיע לרשת?" card and YouTube are pinned afterwards by their own rules, so they don't count here.
     */
    fun orderGroups(groups: List<AddonStreams>): List<AddonStreams> =
        groups.withIndex()
            .sortedWith(compareBy<IndexedValue<AddonStreams>> { groupTier(it.value) }.thenBy { it.index })
            .map { it.value }
            .map(::dubbedFirst)

    /** Inside a Telegram add-on, Hebrew-dubbed files go first (stable), so auto-play and the top row pick them. */
    private fun dubbedFirst(group: AddonStreams): AddonStreams {
        val (dubbed, rest) = group.streams.partition(::isDubbedTelegram)
        return if (dubbed.isEmpty() || rest.isEmpty()) group else group.copy(streams = dubbed + rest)
    }

    /** A Telegram source (ours, Stremiogram, StreamGram, ...) whose file name / caption / label says Hebrew dub. */
    fun isDubbedTelegram(stream: Stream): Boolean {
        if (!isTelegram(stream)) return false
        val text = listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints?.filename).joinToString(" ")
        return com.nuvio.tv.features.telegram.TelegramSearchMatcher.isDubbed(text, "")
    }

    private fun groupTier(group: AddonStreams): Int =
        group.streams
            .filterNot { ShontiReleaseCard.isReleaseCard(it) }
            .minOfOrNull { bestMatchTier(it) } ?: 3

    fun isInAppTelegram(stream: Stream): Boolean =
        stream.addonName.equals(com.nuvio.tv.features.telegram.TelegramStreams.SOURCE_NAME, ignoreCase = true)

    fun isTelegram(stream: Stream): Boolean {
        val addon = stream.addonName
        if (telegramNames.containsMatchIn(addon)) return true
        val name = stream.name.orEmpty()
        return name.equals("Telegram", ignoreCase = true) || telegramNames.containsMatchIn(name)
    }

    /** "Stremiogram" is spelled without "telegram"/"streamgram", so it needs its own name. */
    private val telegramNames = Regex("(?i)telegram|streamgram|stremiogram|stremio-?gram")

    fun isCachedDebrid(stream: Stream): Boolean {
        stream.debridCacheStatus?.let { status ->
            if (status.state == StreamDebridCacheState.CACHED) return true
            if (status.state == StreamDebridCacheState.NOT_CACHED) return false
        }
        if (stream.isDirectDebrid()) return true
        val text = stream.name.orEmpty() + "\n" + stream.description.orEmpty() + "\n" + stream.title.orEmpty()
        if (text.contains("⏳")) return false // our formatter: debrid, not cached yet
        if (text.contains("🏆") || text.contains("מאוחסן") || text.contains("⚡")) return true
        return debridMarker.containsMatchIn(text) || debridNames.containsMatchIn(text)
    }
}
