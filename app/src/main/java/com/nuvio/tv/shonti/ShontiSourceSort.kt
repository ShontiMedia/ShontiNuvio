package com.nuvio.tv.shonti

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.shonti.device.ShontiDeviceCaps
import com.nuvio.tv.shonti.device.ShontiDeviceFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Sort and filter bar on the TV sources page (owner 2026-12-18, after AsafNuvio's TV update; its SourceSort.kt is
 * GPL-3 like this app, ideas and the "best match" score adapted to our own parsers, [ShontiMaxQuality] and
 * [ShontiDeviceFilter]).
 *
 * The build's order stays the default: nothing here changes the list until the viewer picks a sort or a filter.
 * A choice is for the title on screen, unless "for every title" is on. Each profile keeps its own choice. The
 * "מתי יגיע לרשת?" card always stays first and YouTube last (owner rules); the dubbed pick and the last played
 * source are pinned above by the view model as before. Auto-play is not touched (owner order rules).
 */
enum class ShontiSort {
    BUILD_ORDER,
    BEST_MATCH,
    BEST_QUALITY,
    RESOLUTION_THEN_SIZE,
    LARGEST,
    SMALLEST,
}

enum class ShontiResBucket { UHD, FHD, HD_OR_LOWER }
enum class ShontiHdrBucket { DV, HDR, SDR }

data class ShontiSourceFilters(
    val resolutions: Set<ShontiResBucket> = emptySet(),
    val hdr: Set<ShontiHdrBucket> = emptySet(),
    val maxSizeGb: Int? = null,
    val hideCam: Boolean = false,
) {
    val count: Int get() = resolutions.size + hdr.size + (if (maxSizeGb != null) 1 else 0) + (if (hideCam) 1 else 0)
    val active: Boolean get() = count > 0

    companion object {
        val SIZE_STEPS = listOf(5, 10, 20, 40)
    }
}

/** What the connected screen shows and what the box decodes, for the best match. */
data class ShontiScreen(
    val maxHeight: Int,
    val dolbyVision: Boolean,
    val hdr: Boolean,
    val av1Hardware: Boolean,
) {
    companion object {
        val UNKNOWN = ShontiScreen(maxHeight = 2160, dolbyVision = true, hdr = true, av1Hardware = false)

        fun of(caps: ShontiDeviceCaps.Caps): ShontiScreen = ShontiScreen(
            maxHeight = caps.displayMaxHeight.takeIf { it > 0 } ?: 2160,
            dolbyVision = if (caps.hdrKnown) caps.displayDv else true,
            hdr = if (caps.hdrKnown) caps.displayHdr || caps.displayHlg else true,
            av1Hardware = caps.av1.level == ShontiDeviceCaps.Level.HARDWARE,
        )
    }
}

/** The measured connection: its speed, and the heaviest average bitrate it plays with headroom. */
data class ShontiConnection(val mbps: Double, val maxFileMbps: Double)

/**
 * What "best for this screen" plays, and why (owner 2026-12-23, after Nuvio Arc's "Play best for this TV").
 * [line] is "4K · Dolby Vision · 18.4 GB". [fitsSpeed] and [speedMbps] are null while the speed or the file's size is unknown.
 */
data class ShontiBestPick(
    val stream: Stream,
    val line: String,
    val startsAtOnce: Boolean,
    /** The screen's resolution, when the file has all of it. */
    val fullScreenRes: ShontiResBucket?,
    val fitsSpeed: Boolean?,
    val speedMbps: Int?,
)

/** What the rules need about one link; [ShontiSourceRules.factsOf] reads it from the link's texts. */
data class ShontiSourceFacts(
    val height: Int,
    val hdr: ShontiHdrBucket,
    val hdrFallback: Boolean,
    /** -1 CAM/TS/screener, 0 unknown, 1 HDTV/DVD, 2 WEBRip, 3 WEB-DL, 4 BluRay, 5 REMUX. */
    val source: Int,
    val av1: Boolean,
    val hevc: Boolean,
    val avc: Boolean,
    /** 0 none named, 1 lossy (DD, DD+, DTS), 2+ Atmos / lossless. */
    val audio: Int,
    val sizeBytes: Long?,
    /** The name says the picture was enlarged ("AI upscaled"), so its resolution isn't real. */
    val upscaled: Boolean = false,
    /** From a group known for squeezing films into very small files (YTS, MeGusta, ...). */
    val squeezed: Boolean = false,
    /** Says it is dubbed into a language that is neither Hebrew nor English, and names no second sound track. */
    val foreignDub: Boolean = false,
) {
    val cam: Boolean get() = source < 0
}

/** Pure rules, apart from Android so they can be tested. */
object ShontiSourceRules {

    const val GB = 1024L * 1024L * 1024L

    fun res(height: Int): ShontiResBucket? = when {
        height >= 2160 -> ShontiResBucket.UHD
        height >= 1080 -> ShontiResBucket.FHD
        height > 0 -> ShontiResBucket.HD_OR_LOWER
        else -> null
    }

    private fun heightOf(resolutionRank: Int): Int = when (resolutionRank) {
        4 -> 2160
        3 -> 1080
        2 -> 720
        1 -> 480
        else -> 0
    }

    private val MARKED_SIZE = Regex("(?:\uD83D\uDCBE|\uD83D\uDCE6)\\s*([0-9]+(?:[.,][0-9]+)?\\s*[KMGT]i?B)", RegexOption.IGNORE_CASE)

    /**
     * The file's own size: the add-on's size field, else the size its text marks with 💾 / 📦 (a name can carry a
     * season pack's size first), else the biggest size written in the text.
     */
    fun sizeOf(knownSize: Long?, texts: List<String?>, textSize: Long): Long? {
        knownSize?.takeIf { it > 0 }?.let { return it }
        texts.firstNotNullOfOrNull { t -> t?.let { MARKED_SIZE.find(it)?.groupValues?.get(1) } }
            ?.let { ShontiMaxQuality.sizeFromText(it) }?.takeIf { it > 0 }?.let { return it }
        return textSize.takeIf { it > 0 }
    }

    fun factsOf(stream: Stream): ShontiSourceFacts {
        val rank = ShontiMaxQuality.rank(stream)
        val info = ShontiDeviceFilter.parse(stream)
        val hdr = when {
            info.dv -> ShontiHdrBucket.DV
            info.hdr10 || info.hdr10Plus || info.hlg -> ShontiHdrBucket.HDR
            else -> ShontiHdrBucket.SDR
        }
        return ShontiSourceFacts(
            height = heightOf(rank.resolution),
            hdr = hdr,
            hdrFallback = info.dv && !info.dvOnly,
            source = rank.source,
            av1 = info.av1,
            hevc = info.hevc,
            avc = info.avc,
            audio = rank.audio,
            sizeBytes = sizeOf(
                stream.behaviorHints?.videoSize,
                listOf(stream.description, stream.title, stream.name),
                rank.sizeBytes,
            ),
            upscaled = isUpscaled(textOf(stream)),
            squeezed = isSqueezed(textOf(stream)),
            foreignDub = isForeignDub(textOf(stream)),
        )
    }

    private fun textOf(stream: Stream): String =
        listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints?.filename).joinToString("\n")

    // Both lists and the smallest believable bitrates below are from NuvioAlpha's RecommendedSource.kt (GPL-3).
    private val UPSCALED = Regex("(?<![A-Za-z0-9])(ai[ ._-]?)?(upscaled?|ai[ ._-]?enhanced)(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
    private val SQUEEZING_GROUP = Regex("(?<![A-Za-z0-9])(yts|yify|megusta|axxo|msd|mhd|nhd|nsd)(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)

    fun isUpscaled(text: String): Boolean = UPSCALED.containsMatchIn(text)
    fun isSqueezed(text: String): Boolean = SQUEEZING_GROUP.containsMatchIn(text)

    // A link that says it is dubbed, or a mark used only for dubs. "Latino", "VFF" and the like name the dub's language.
    private val DUBBED = Regex(
        "(?<![\\p{L}0-9])(dubbed|dublado|dublaj|doubl\u00E9|doublage|dubbing|truefrench|vff|vfq|vfi|latino|\u0434\u0443\u0431\u043B\u044F\u0436|\u0434\u0443\u0431\u043B\u0438\u0440\u043E\u0432\u0430\u043D\\p{L}*)(?![\\p{L}0-9])" +
            "|(?<![\\p{L}0-9])(ita|hin|hindi|rus|russian|spa|spanish|ger|german|fre|french|por|tur|turkish|pol|polish|tam|tamil|tel|telugu|ukr|ara|arabic)[ ._-]?dub(?![\\p{L}0-9])",
        RegexOption.IGNORE_CASE,
    )
    private val MANY_TRACKS = Regex("(?<![A-Za-z0-9])(multi|dual)(?![A-Za-z0-9])|(multi|dual)[ ._-]?audio", RegexOption.IGNORE_CASE)
    private val HEBREW_SOUND = Regex("(?<![A-Za-z])(heb|hebrew|heb[ ._-]?dub(bed)?)(?![A-Za-z])|\u05E2\u05D1\u05E8\u05D9\u05EA|\u05DE\u05D3\u05D5\u05D1\u05D1|\uD83C\uDDEE\uD83C\uDDF1", RegexOption.IGNORE_CASE)
    private val ENGLISH_SOUND = Regex("(?<![A-Za-z])(eng|english)(?![A-Za-z])|\uD83C\uDDEC\uD83C\uDDE7|\uD83C\uDDFA\uD83C\uDDF8", RegexOption.IGNORE_CASE)
    private val SUBTITLE_NOTE = Regex("(?<![A-Za-z])(eng|english|heb|hebrew)[ ._-]*e?subs?(titles?)?(?![A-Za-z])", RegexOption.IGNORE_CASE)

    /**
     * Usually a dub into some other language, so any other link is better (after AsafNuvio, GPL-3, 2026-12-26). Only
     * links that say so: a film in its own foreign language is not a dub.
     */
    fun isForeignDub(text: String): Boolean {
        if (!DUBBED.containsMatchIn(text) || MANY_TRACKS.containsMatchIn(text)) return false
        val sound = SUBTITLE_NOTE.replace(text, " ")
        return !HEBREW_SOUND.containsMatchIn(sound) && !ENGLISH_SOUND.containsMatchIn(sound)
    }

    /**
     * The file can't hold what its label says: an enlarged picture, or far too small for its resolution and source
     * ("4K REMUX" of 6 GB). The size counts only when the title's real length is known.
     */
    fun isDoubtful(facts: ShontiSourceFacts, runtimeSeconds: Int, runtimeKnown: Boolean): Boolean {
        if (facts.upscaled) return true
        if (!runtimeKnown) return false
        val mbps = bitrateMbps(facts, runtimeSeconds) ?: return false
        val remux = facts.source == 5
        val bluray = facts.source == 4
        val least = when {
            facts.height >= 2160 -> if (remux) 25.0 else if (bluray) 13.6 else 4.6
            facts.height >= 1080 -> {
                val full = if (remux) 13.6 else if (bluray) 6.8 else 1.7
                // The newer codecs need about half as much; 4K always has one of them.
                if ((facts.hevc || facts.av1) && !remux) full / 2 else full
            }
            else -> return false
        }
        return mbps < least
    }

    /**
     * A link with no resolution in its texts is hidden by a resolution filter: it can't be told. A link with no size stays under a
     * size filter (2026-12-20: "up to 20GB" hid every ערוצי ישראל / Idan-Box episode and the build refresh card, none of which has a size).
     */
    fun passes(filters: ShontiSourceFilters, facts: ShontiSourceFacts): Boolean {
        if (filters.resolutions.isNotEmpty() && res(facts.height) !in filters.resolutions) return false
        if (filters.hdr.isNotEmpty() && facts.hdr !in filters.hdr) return false
        filters.maxSizeGb?.let { max ->
            val size = facts.sizeBytes
            if (size != null && size > 0 && size > max * GB) return false
        }
        if (filters.hideCam && facts.cam) return false
        return true
    }

    /** Stable: equal or unknown sizes keep the incoming order, unknown sizes last. */
    fun <T> bySize(items: List<T>, largestFirst: Boolean, size: (T) -> Long?): List<T> {
        val (known, unknown) = items.partition { (size(it) ?: 0L) > 0L }
        val sorted = if (largestFirst) known.sortedByDescending { size(it) } else known.sortedBy { size(it) }
        return sorted + unknown
    }

    /** Resolution first, then the bigger file; unknown resolution last. Stable. */
    fun <T> byResolutionThenSize(items: List<T>, facts: (T) -> ShontiSourceFacts): List<T> =
        items.sortedWith(compareByDescending<T> { facts(it).height }.thenByDescending { facts(it).sizeBytes ?: 0L })

    /**
     * "Best match" for this TV box (after AsafNuvio's score, which follows the phone's Smart Streams): a link that
     * starts at once first, then the sharpest picture the screen shows, an HDR kind the screen takes, a bitrate
     * that suits the resolution, a codec the box decodes in hardware, the release's source and sound. A link this
     * device can't play well, a cinema copy, a file too heavy for the measured [connection], or one that can't
     * hold what its label says ([isDoubtful]) sinks, and so does a dub into a foreign language. Higher is better.
     */
    fun matchScore(
        screen: ShontiScreen,
        startsAtOnce: Boolean,
        playsWell: Boolean,
        facts: ShontiSourceFacts,
        runtimeSeconds: Int,
        connection: ShontiConnection? = null,
        runtimeKnown: Boolean = false,
    ): Double {
        var score = if (startsAtOnce) 40.0 else 0.0
        if (!playsWell) score -= 60.0
        // More than the whole gap between a 4K Dolby Vision file and a plain 1080p one that both start at once.
        if (fitsSpeed(connection, facts, runtimeSeconds) == false) score -= 45.0
        // The same for a false 4K label against a real 1080p file. A squeezed file loses to others that start as fast.
        if (isDoubtful(facts, runtimeSeconds, runtimeKnown)) score -= 45.0
        if (facts.squeezed) score -= 12.0
        // More than an instant 4K Dolby Vision file gains over a plain 1080p one that has to load.
        if (facts.foreignDub) score -= 80.0

        val height = facts.height
        val target = screen.maxHeight.coerceIn(720, 2160)
        score += if (height <= 0) 15.0 else 30.0 * minOf(height, target) / target
        // More lines than the screen shows: the box scales it down and a heavier file buys nothing.
        if (height > target + 100) score -= 25.0

        val mbps = bitrateMbps(facts, runtimeSeconds)
        val lines = if (height > 0) minOf(height, target) else target
        val (low, high) = when {
            lines <= 800 -> 1.5 to 5.0
            lines <= 1300 -> 4.0 to 12.0
            lines <= 1700 -> 6.0 to 25.0
            else -> 12.0 to 60.0
        }
        score += when {
            mbps == null -> 4.0
            mbps < low -> 10.0 * mbps / low
            mbps <= high -> 10.0
            else -> 10.0 - minOf(30.0, 10.0 * kotlin.math.log2(mbps / high))
        }

        score += when {
            facts.av1 -> if (screen.av1Hardware) 6.0 else -40.0
            facts.hevc -> 6.0
            facts.avc -> 4.0
            else -> 0.0
        }

        score += when (facts.hdr) {
            ShontiHdrBucket.DV -> when {
                screen.dolbyVision -> 22.0
                screen.hdr && facts.hdrFallback -> 14.0
                facts.hdrFallback -> 0.0
                // Dolby Vision alone on a screen without it: the colours can come out wrong.
                else -> -20.0
            }
            ShontiHdrBucket.HDR -> if (screen.hdr) 14.0 else 0.0
            ShontiHdrBucket.SDR -> 0.0
        }

        score += when (facts.source) {
            5, 4, 3 -> 6.0
            2 -> 3.0
            0 -> 2.0
            else -> 1.0
        }
        score += if (facts.audio >= 1) 3.0 else 0.0

        if (facts.cam) score -= 100.0
        return score
    }

    private fun bitrateMbps(facts: ShontiSourceFacts, runtimeSeconds: Int): Double? =
        facts.sizeBytes?.takeIf { it > 0 && runtimeSeconds > 0 }?.let { it * 8.0 / runtimeSeconds / 1_000_000.0 }

    /** Whether the connection carries this file; null when it can't be told (a season pack's size reads as an absurd bitrate). */
    fun fitsSpeed(connection: ShontiConnection?, facts: ShontiSourceFacts, runtimeSeconds: Int): Boolean? {
        val max = connection?.maxFileMbps ?: return null
        val mbps = bitrateMbps(facts, runtimeSeconds)?.takeIf { it <= MAX_PLAUSIBLE_MBPS } ?: return null
        return mbps <= max
    }

    private const val MAX_PLAUSIBLE_MBPS = 200.0

    /** The screen's resolution when the file has all of it, else null. */
    fun fullScreenRes(screen: ShontiScreen, facts: ShontiSourceFacts): ShontiResBucket? =
        res(screen.maxHeight)?.takeIf { it != ShontiResBucket.HD_OR_LOWER && it == res(facts.height) }

    /** "4K · Dolby Vision · 18.4 GB" for the link the button plays. */
    fun describe(facts: ShontiSourceFacts): String {
        val res = when (res(facts.height)) {
            ShontiResBucket.UHD -> "4K"
            ShontiResBucket.FHD -> "1080p"
            ShontiResBucket.HD_OR_LOWER -> "${facts.height}p"
            null -> null
        }
        val hdr = when (facts.hdr) {
            ShontiHdrBucket.DV -> "Dolby Vision"
            ShontiHdrBucket.HDR -> "HDR"
            ShontiHdrBucket.SDR -> null
        }
        val size = facts.sizeBytes?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f GB", it.toDouble() / GB) }
        return listOfNotNull(res, hdr, size).joinToString(" · ")
    }

    /** The release-dates card and YouTube results never take part: the card stays first, YouTube last. */
    fun isFixed(stream: Stream): Boolean = ShontiReleaseCard.isReleaseCard(stream) || stream.ytId != null
}

/**
 * One sources page's sort and filters. The view model routes its list through [apply]; the screen shows [state].
 * [startsAtOnce] and [playsWell] come from the view model (cached debrid, and the device filter's verdict).
 */
class ShontiSourceView(private val prefs: SharedPreferences) {

    data class State(
        val sort: ShontiSort,
        val filters: ShontiSourceFilters,
        val rememberForAll: Boolean,
        val shown: Int = 0,
        val total: Int = 0,
    )

    /** Shonti page switch: off, the sources page is exactly as before (no bar, no star, nothing reordered). */
    val enabled: Boolean = prefs.getBoolean(KEY_ENABLED, true)

    @Volatile var screen: ShontiScreen = ShontiScreen.UNKNOWN
    @Volatile var runtimeSeconds: Int = 120 * 60

    /** Whether [runtimeSeconds] is the title's own length, not a guess. */
    @Volatile var runtimeKnown: Boolean = false

    /** The measured connection, taken once per load so the order never shifts; null: unknown, or speed is not to count. */
    @Volatile var connection: ShontiConnection? = null

    private val factsCache = HashMap<String, ShontiSourceFacts>()

    private val _state = MutableStateFlow(
        State(
            sort = if (enabled) loadSort() else ShontiSort.BUILD_ORDER,
            filters = if (enabled) loadFilters() else ShontiSourceFilters(),
            rememberForAll = prefs.getBoolean(KEY_REMEMBER, false),
        )
    )
    val state: StateFlow<State> = _state.asStateFlow()

    val sort: ShontiSort get() = _state.value.sort
    val filters: ShontiSourceFilters get() = _state.value.filters

    /** A sort other than the build's order is chosen: the view model then leaves out its own "max quality" pin. */
    val sorting: Boolean get() = enabled && sort != ShontiSort.BUILD_ORDER

    /** Something is chosen, so [apply] changes the list. */
    val active: Boolean get() = enabled && (sort != ShontiSort.BUILD_ORDER || filters.active)

    fun setSort(sort: ShontiSort) {
        _state.value = _state.value.copy(sort = sort)
        saveIfRemembered()
    }

    fun setFilters(filters: ShontiSourceFilters) {
        _state.value = _state.value.copy(filters = filters)
        saveIfRemembered()
    }

    fun setRememberForAll(on: Boolean) {
        _state.value = _state.value.copy(rememberForAll = on)
        prefs.edit().putBoolean(KEY_REMEMBER, on).apply()
        if (on) saveIfRemembered() else prefs.edit().remove(KEY_SORT).remove(KEY_FILTERS).apply()
    }

    /** The build's order and no filters, here and for every title. */
    fun reset() {
        _state.value = _state.value.copy(sort = ShontiSort.BUILD_ORDER, filters = ShontiSourceFilters())
        prefs.edit().remove(KEY_SORT).remove(KEY_FILTERS).apply()
    }

    private fun counted(shown: Int, total: Int) {
        val current = _state.value
        if (current.shown != shown || current.total != total) _state.value = current.copy(shown = shown, total = total)
    }

    fun facts(stream: Stream, key: String): ShontiSourceFacts =
        synchronized(factsCache) { factsCache.getOrPut(key) { ShontiSourceRules.factsOf(stream) } }

    /**
     * The filters, then the chosen order, over the whole list (add-ons mixed). The release-dates card stays first
     * and YouTube last, and neither is filtered.
     */
    fun apply(
        streams: List<Stream>,
        keyOf: (Stream) -> String,
        startsAtOnce: (Stream) -> Boolean,
        playsWell: (Stream) -> Boolean,
    ): List<Stream> {
        if (!active || streams.isEmpty()) {
            counted(streams.size, streams.size)
            return streams
        }
        val cards = streams.filter(ShontiReleaseCard::isReleaseCard)
        val youtube = streams.filter { it.ytId != null && !ShontiReleaseCard.isReleaseCard(it) }
        val rest = streams.filterNot(ShontiSourceRules::isFixed)
        val f = filters
        val kept = rest.filter { ShontiSourceRules.passes(f, facts(it, keyOf(it))) }
        val ordered = when (sort) {
            ShontiSort.BUILD_ORDER -> kept
            ShontiSort.BEST_MATCH -> matchOrder(kept, keyOf, startsAtOnce, playsWell)
            ShontiSort.BEST_QUALITY -> kept.map { it to ShontiMaxQuality.rank(it) }
                .sortedWith(compareBy(ShontiMaxQuality.ORDER) { it.second })
                .let { ranked -> ranked.filter { it.second.source >= 0 } + ranked.filter { it.second.source < 0 } }
                .map { it.first }
            ShontiSort.RESOLUTION_THEN_SIZE -> ShontiSourceRules.byResolutionThenSize(kept) { facts(it, keyOf(it)) }
            ShontiSort.LARGEST -> ShontiSourceRules.bySize(kept, largestFirst = true) { facts(it, keyOf(it)).sizeBytes }
            ShontiSort.SMALLEST -> ShontiSourceRules.bySize(kept, largestFirst = false) { facts(it, keyOf(it)).sizeBytes }
        }
        counted(shown = ordered.size, total = rest.size)
        return cards + ordered + youtube
    }

    private fun matchOrder(
        items: List<Stream>,
        keyOf: (Stream) -> String,
        startsAtOnce: (Stream) -> Boolean,
        playsWell: (Stream) -> Boolean,
    ): List<Stream> {
        val screen = screen
        val runtime = runtimeSeconds
        val connection = connection
        val known = runtimeKnown
        return items
            .map { it to ShontiSourceRules.matchScore(screen, startsAtOnce(it), playsWell(it), facts(it, keyOf(it)), runtime, connection, known) }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /**
     * The best link for this box and screen among [shown], with its line: the one "best match" puts first, unless it
     * did not open lately ([failedLately]) and there is another.
     */
    fun bestForScreen(
        shown: List<Stream>,
        keyOf: (Stream) -> String,
        startsAtOnce: (Stream) -> Boolean,
        playsWell: (Stream) -> Boolean,
        failedLately: (Stream) -> Boolean = { false },
    ): ShontiBestPick? {
        if (!enabled) return null
        val candidates = shown.filterNot(ShontiSourceRules::isFixed).filterNot { facts(it, keyOf(it)).cam }
        if (candidates.size < 2) return null
        val ranked = matchOrder(candidates, keyOf, startsAtOnce, playsWell)
        val best = ranked.firstOrNull { !failedLately(it) } ?: ranked.first()
        val facts = facts(best, keyOf(best))
        val fits = ShontiSourceRules.fitsSpeed(connection, facts, runtimeSeconds)
        return ShontiBestPick(
            stream = best,
            line = ShontiSourceRules.describe(facts),
            startsAtOnce = startsAtOnce(best),
            fullScreenRes = ShontiSourceRules.fullScreenRes(screen, facts),
            fitsSpeed = fits,
            speedMbps = if (fits == null) null else connection?.mbps?.toInt()?.takeIf { it > 0 },
        )
    }

    private fun saveIfRemembered() {
        if (!_state.value.rememberForAll) return
        prefs.edit()
            .putString(KEY_SORT, _state.value.sort.name)
            .putString(KEY_FILTERS, encode(_state.value.filters))
            .apply()
    }

    private fun loadSort(): ShontiSort =
        prefs.getString(KEY_SORT, null)?.let { name -> ShontiSort.entries.firstOrNull { it.name == name } }
            ?: ShontiSort.BUILD_ORDER

    private fun loadFilters(): ShontiSourceFilters =
        prefs.getString(KEY_FILTERS, null)?.let(::decode) ?: ShontiSourceFilters()

    companion object {
        private const val KEY_SORT = "sort"
        private const val KEY_FILTERS = "filters"
        private const val KEY_REMEMBER = "remember_for_all"
        private const val KEY_ENABLED = "bar_enabled"
        private const val FILE = "shonti_source_sort"

        /** Each profile keeps its own sort, filters and switch. */
        fun prefs(context: Context, profileId: Int): SharedPreferences =
            context.applicationContext.getSharedPreferences("${FILE}_p$profileId", Context.MODE_PRIVATE)

        fun isEnabled(context: Context, profileId: Int): Boolean = prefs(context, profileId).getBoolean(KEY_ENABLED, true)

        fun setEnabled(context: Context, profileId: Int, on: Boolean) {
            prefs(context, profileId).edit().putBoolean(KEY_ENABLED, on).apply()
        }

        internal fun encode(f: ShontiSourceFilters): String = listOf(
            f.resolutions.joinToString(",") { it.name },
            f.hdr.joinToString(",") { it.name },
            f.maxSizeGb?.toString().orEmpty(),
            if (f.hideCam) "1" else "",
        ).joinToString(";")

        internal fun decode(text: String): ShontiSourceFilters = runCatching {
            val parts = text.split(';')
            fun <E : Enum<E>> set(part: String?, all: Array<E>): Set<E> =
                part.orEmpty().split(',').mapNotNull { name -> all.firstOrNull { it.name == name } }.toSet()
            ShontiSourceFilters(
                resolutions = set(parts.getOrNull(0), ShontiResBucket.entries.toTypedArray()),
                hdr = set(parts.getOrNull(1), ShontiHdrBucket.entries.toTypedArray()),
                maxSizeGb = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it in ShontiSourceFilters.SIZE_STEPS },
                hideCam = parts.getOrNull(3) == "1",
            )
        }.getOrDefault(ShontiSourceFilters())
    }
}
