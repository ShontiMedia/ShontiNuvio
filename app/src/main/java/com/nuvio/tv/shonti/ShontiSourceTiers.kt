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
     * Owner rule 2026-12-18: ONE Hebrew-dubbed Telegram file (the best fit for this device) is pinned above all of
     * these by [ShontiDubbedPick]; the other Telegram files keep their place at the end.
     */
    fun bestMatchTier(stream: Stream): Int = when {
        // Owner 2026-12-20: "ערוצי ישראל" (the channel's own site, right episode) comes before everything, Telegram included.
        isIlVod(stream) -> -1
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

    private val mobileName = Regex("(?i)^shonti\\b.*(\\bmobile\\b|\\b(1080|720)p\\b)")
    private val debridName = Regex("(?i)^shonti debrid\\b")

    /**
     * Owner 2026-12-25: on TV the full debrid add-on (Shonti Debrid, up to 4K) comes before Shonti Mobile (up to 1080p),
     * also when Mobile was installed first. Only Mobile moves, to right after the last Shonti Debrid in [names].
     */
    fun mobileAfterDebrid(names: List<String>): List<String> {
        val lastDebrid = names.indexOfLast { debridName.containsMatchIn(it) && !mobileName.containsMatchIn(it) }
        val early = names.take(maxOf(lastDebrid, 0)).filter { mobileName.containsMatchIn(it) }
        if (early.isEmpty()) return names
        val head = names.take(lastDebrid + 1).filterNot { mobileName.containsMatchIn(it) }
        return head + early + names.drop(lastDebrid + 1)
    }

    /**
     * The flat "הכול" list in the same tiers, one file at a time (owner 2026-12-18): an add-on that mixes free files with
     * a few debrid ones (Shonti Data / Anime Data with a user's own "TB Instant") must not pull its free files above
     * Shonti Debrid. Release card stays first, YouTube last; files in the same tier keep their order.
     */
    fun orderFlat(streams: List<Stream>, hebrewDubFirst: Boolean = true): List<Stream> =
        streams
            // The keys are found once per file, not in every comparison: each one reads the file's texts with regexes.
            .map { stream ->
                val tier = flatTier(stream)
                FlatKey(
                    stream = stream,
                    tier = tier,
                    // Owner 2026-12-19: inside debrid, our debrid add-on (Shonti Debrid) first, then files another
                    // add-on (Shonti Data, Anime Data) only turned into debrid through the app's own debrid ("TB Instant").
                    inAppDebrid = if (tier == 0 && isInAppDebrid(stream)) 1 else 0,
                    // Owner 2026-12-18: inside debrid / free, Hebrew-audio files first, across add-ons (a Hebrew
                    // debrid file of Shonti Debrid was below 14 foreign files of another add-on). Telegram keeps its
                    // order: its dubbed file is pinned by ShontiDubbedPick.
                    foreign = if (hebrewDubFirst && tier in 0..1 && hasHebrewAudio(stream)) 0 else 1,
                )
            }
            // Stable: files with the same keys keep their order.
            .sortedWith(compareBy<FlatKey> { it.tier }.thenBy { it.inAppDebrid }.thenBy { it.foreign })
            .map { it.stream }

    private class FlatKey(val stream: Stream, val tier: Int, val inAppDebrid: Int, val foreign: Int)

    /**
     * Hebrew audio: a Hebrew-dub name (מדובב, HebDub, ...) or our AIOStreams card's audio line ("🗣️" with 🇮🇱,
     * e.g. "🗣️ 🇬🇧,🇮🇱"), which a MULTI release with a Hebrew track shows though its name doesn't say so.
     */
    fun hasHebrewAudio(stream: Stream): Boolean {
        if (ShontiHebrewBadge.isDubbed(stream)) return true
        val text = listOfNotNull(stream.name, stream.title, stream.description).joinToString("\n")
        return text.lineSequence().any { line -> line.contains("🗣") && line.contains("🇮🇱") }
    }

    private fun flatTier(stream: Stream): Int = when {
        ShontiReleaseCard.isReleaseCard(stream) -> -2
        ShontiYoutubeLast.isYoutube(stream) -> 9
        else -> bestMatchTier(stream)
    }

    /** A Telegram source (ours, Stremiogram, StreamGram, ...) whose file name / caption / label says Hebrew dub. */
    fun isDubbedTelegram(stream: Stream): Boolean {
        if (!isTelegram(stream)) return false
        val text = listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints?.filename).joinToString(" ")
        return com.nuvio.tv.features.telegram.TelegramSearchMatcher.isDubbed(text, "")
    }

    /** Twice [bestMatchTier], +1 for a debrid file that only the app's own debrid made (so it sorts after our debrid add-on). */
    private fun groupTier(group: AddonStreams): Int =
        group.streams
            .filterNot { ShontiReleaseCard.isReleaseCard(it) }
            .minOfOrNull {
                val tier = bestMatchTier(it)
                tier * 2 + if (tier == 0 && isInAppDebrid(it)) 1 else 0
            } ?: 6

    /**
     * A file the app's own debrid (Settings > Debrid, e.g. a user's TorBox) checked or resolved: the add-on sent a
     * torrent, not a debrid link ("FHD TB Instant" under Shonti Data). Our debrid add-on's links have neither flag.
     */
    fun isInAppDebrid(stream: Stream): Boolean = stream.debridCacheStatus != null || stream.isDirectDebrid()

    /** A "ערוצי ישראל" link from the channel's own site (not its YouTube copy, which stays last). */
    fun isIlVod(stream: Stream): Boolean =
        stream.ytId == null && (
            stream.addonName.equals(com.nuvio.tv.features.ilvod.IlVodAddon.SOURCE_NAME, ignoreCase = true) ||
                stream.name?.startsWith(com.nuvio.tv.features.ilvod.IlVodAddon.SOURCE_NAME + "\n") == true
            )

    fun isInAppTelegram(stream: Stream): Boolean =
        stream.addonName.equals(com.nuvio.tv.features.telegram.TelegramStreams.SOURCE_NAME, ignoreCase = true)

    fun isTelegram(stream: Stream): Boolean {
        val addon = stream.addonName
        if (telegramNames.containsMatchIn(addon)) return true
        val name = stream.name.orEmpty()
        return name.equals("Telegram", ignoreCase = true) || telegramNames.containsMatchIn(name)
    }

    /** The same by the add-on's name alone, for the source that is playing. */
    fun isTelegramName(addonName: String): Boolean = telegramNames.containsMatchIn(addonName)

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
