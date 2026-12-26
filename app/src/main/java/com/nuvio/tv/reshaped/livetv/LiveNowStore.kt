package com.nuvio.tv.reshaped.livetv

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** A channel saved for Home, with the programmes it shows over the next hours. */
@Immutable
internal data class LiveNowSaved(
    val channel: LiveTvChannel,
    val programmes: List<LiveTvProgramme>,
    /** Whether Home may play it: a Stalker link is made per play, so those channels only show their logo. */
    val canPreview: Boolean,
)

/** A card of Home's "Live now" row. */
@Immutable
data class LiveNowEntry(
    val channel: LiveTvChannel,
    val now: LiveTvProgramme?,
    val next: LiveTvProgramme?,
    val canPreview: Boolean,
)

/**
 * ShontiNuvio (idea from FusionTv, 2026-12-26): the channels of Home's "Live now" row.
 *
 * Home never holds the channel list or the guide. Live TV writes a dozen channels and their next
 * programmes to a small file whenever it has them loaded, and Home reads only that file. On TVs
 * with enough memory, Home asks Live TV to load by itself when the file is missing or runs out.
 */
object LiveNowStore {
    private const val TAG = "LiveNowStore"
    private const val PREFS = "shonti_home"
    private const val KEY_ON = "live_now_row"
    private const val MAX_CHANNELS = 12
    private const val MAX_PROGRAMMES = 40
    private const val DESCRIPTION_CHARS = 280
    private const val AHEAD_MS = 24L * 60 * 60 * 1000
    /** The saved channels are read again after this long, even with programmes left. */
    private const val MAX_AGE_MS = 12L * 60 * 60 * 1000
    /** A refresh that brought nothing is not tried again sooner. */
    private const val RETRY_MS = 60L * 60 * 1000
    private const val REFRESH_TIMEOUT_MS = 120_000L
    /** Live TV writes the file a moment after its guide is read. */
    private const val REFRESH_SETTLE_MS = 5_000L

    /** Home is seen by the whole family: such channels stay in Live TV only, even as favourites. */
    private val ADULT = Regex("""\b(xxx|adults?|porn\w*|18\+|erotic\w*|playboy|hustler)|\+18\b|מבוגרים|אירוטי|פורנו""", RegexOption.IGNORE_CASE)

    private val onState = MutableStateFlow(true)
    @Volatile private var onLoaded = false

    private val _entries = MutableStateFlow<List<LiveNowEntry>>(emptyList())
    /** What the row shows now; empty while it is hidden. */
    val entries: StateFlow<List<LiveNowEntry>> = _entries.asStateFlow()

    private class Saved(val profileId: Int, val savedAtMs: Long, val items: List<LiveNowSaved>)

    @Volatile private var saved: Saved? = null
    @Volatile private var shownProfileId: Int? = null
    @Volatile private var refreshedAtMs = 0L

    fun enabled(context: Context): StateFlow<Boolean> {
        if (!onLoaded) {
            synchronized(this) {
                if (!onLoaded) {
                    onState.value = prefs(context).getBoolean(KEY_ON, true)
                    onLoaded = true
                }
            }
        }
        return onState.asStateFlow()
    }

    fun setEnabled(context: Context, on: Boolean) {
        enabled(context)
        onState.value = on
        prefs(context).edit().putBoolean(KEY_ON, on).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun file(context: Context, profileId: Int) = File(context.applicationContext.filesDir, "live_tv/home_row_$profileId.json")

    /** Shows [profileId]'s row, or nothing for null (a kids profile, or the row is off). */
    suspend fun show(context: Context, profileId: Int?) {
        shownProfileId = profileId
        if (profileId == null) {
            _entries.value = emptyList()
            return
        }
        if (saved?.profileId != profileId) {
            _entries.value = emptyList()
            val read = withContext(Dispatchers.IO) { read(file(context, profileId), profileId) }
            // Live TV may have written newer channels meanwhile.
            if (saved?.profileId != profileId) saved = read
        }
        tick()
    }

    /** Moves the cards on to the programmes of [nowMs]; an unchanged row stays the same object for Home. */
    fun tick(nowMs: Long = LiveTvClock.nowEpochMs()) {
        val current = saved
        if (shownProfileId == null || current?.profileId != shownProfileId) return
        _entries.value = entriesAt(current?.items.orEmpty(), nowMs)
    }

    internal fun entriesAt(items: List<LiveNowSaved>, nowMs: Long): List<LiveNowEntry> = items.map { item ->
        LiveNowEntry(
            channel = item.channel,
            now = item.programmes.firstOrNull { it.startEpochMs <= nowMs && nowMs < it.stopEpochMs },
            next = item.programmes.firstOrNull { it.startEpochMs > nowMs },
            canPreview = item.canPreview,
        )
    }

    /** Called by Live TV when its channels, guide or favourites changed. */
    internal suspend fun save(
        context: Context,
        profileId: Int,
        state: LiveTvUiState,
        nowMs: Long,
        schedule: (String) -> List<LiveTvProgramme>,
        isStalker: (LiveTvChannel) -> Boolean,
    ) = withContext(Dispatchers.IO) {
        val items = pick(
            shown = state.shownChannels,
            favoriteUrls = state.favoriteUrls,
            recentUrls = LiveTvLauncherRecents.list(context).map { it.streamUrl },
        ).map { channel ->
            LiveNowSaved(
                channel = channel.copy(logoUrl = state.logoFor(channel)),
                programmes = schedule(channel.guideKey)
                    .filter { it.stopEpochMs > nowMs && it.startEpochMs < nowMs + AHEAD_MS }
                    .take(MAX_PROGRAMMES)
                    .map { it.copy(description = it.description?.trim()?.take(DESCRIPTION_CHARS)) },
                canPreview = !isStalker(channel),
            )
        }
        saved = Saved(profileId, nowMs, items)
        tick(nowMs)
        runCatching {
            val target = file(context, profileId)
            target.parentFile?.mkdirs()
            val temp = File(target.path + ".tmp")
            temp.writeText(write(nowMs, items))
            if (!temp.renameTo(target)) temp.delete()
        }.onFailure { Log.w(TAG, "save failed", it) }
        Unit
    }

    /** Favourites first, then the channels last watched, then the top of the list; only ones the viewer did not hide. */
    internal fun pick(
        shown: List<LiveTvChannel>,
        favoriteUrls: Set<String>,
        recentUrls: List<String>,
        max: Int = MAX_CHANNELS,
    ): List<LiveTvChannel> {
        val picked = LinkedHashMap<String, LiveTvChannel>()
        fun add(channel: LiveTvChannel) {
            if (picked.size < max && !ADULT.containsMatchIn(channel.name) && !ADULT.containsMatchIn(channel.group)) {
                picked.putIfAbsent(channel.streamUrl, channel)
            }
        }
        val recent = recentUrls.toHashSet()
        val recentChannels = HashMap<String, LiveTvChannel>()
        shown.forEach { channel ->
            if (channel.streamUrl in favoriteUrls) add(channel)
            if (channel.streamUrl in recent) recentChannels.putIfAbsent(channel.streamUrl, channel)
        }
        recentUrls.forEach { url -> recentChannels[url]?.let(::add) }
        for (channel in shown) {
            if (picked.size >= max) break
            add(channel)
        }
        return picked.values.toList()
    }

    /** Whether Home should ask Live TV to load: nothing saved, saved long ago, or most programmes ran out. */
    internal fun isStale(savedAtMs: Long, items: List<LiveNowSaved>, nowMs: Long): Boolean {
        if (nowMs - savedAtMs !in 0 until MAX_AGE_MS) return true
        val withGuide = items.filter { it.programmes.isNotEmpty() }
        return withGuide.isNotEmpty() && withGuide.count { it.programmes.last().stopEpochMs <= nowMs } * 2 > withGuide.size
    }

    /**
     * Loads Live TV in the background when the row needs it; it lets go of everything again a few
     * minutes later. Never on TVs with little memory: there the row lives off what Live TV saved.
     */
    suspend fun refreshIfStale(context: Context, profileId: Int) {
        val nowMs = LiveTvClock.nowEpochMs()
        val current = saved?.takeIf { it.profileId == profileId }
        if (current != null && !isStale(current.savedAtMs, current.items, nowMs)) return
        if (nowMs - refreshedAtMs in 0 until RETRY_MS || LiveTvDevice.isLowMemory(context)) return
        refreshedAtMs = nowMs
        LiveTvRepository.ensureLoaded(context, profileId)
        // Collecting keeps Live TV loading: it pauses its guide while nothing shows it.
        withTimeoutOrNull(REFRESH_TIMEOUT_MS) {
            LiveTvRepository.uiState.first { it.isLoaded && !it.isLoading && !it.isEpgLoading }
            delay(REFRESH_SETTLE_MS)
        }
    }

    internal fun write(savedAtMs: Long, items: List<LiveNowSaved>): String = JSONObject().apply {
        put("at", savedAtMs)
        put("channels", JSONArray().apply {
            items.forEach { item ->
                val channel = item.channel
                put(JSONObject().apply {
                    put("u", channel.streamUrl)
                    put("n", channel.name)
                    put("l", channel.logoUrl.orEmpty())
                    put("g", channel.group)
                    put("k", channel.guideKey)
                    put("p", item.canPreview)
                    put("h", JSONObject().apply { channel.headers.forEach { (name, value) -> put(name, value) } })
                    put("s", JSONArray().apply {
                        item.programmes.forEach { programme ->
                            put(JSONObject().apply {
                                put("t", programme.title)
                                put("a", programme.startEpochMs)
                                put("z", programme.stopEpochMs)
                                programme.description?.takeIf(String::isNotBlank)?.let { put("d", it) }
                                programme.image?.let { put("i", it) }
                            })
                        }
                    })
                })
            }
        })
    }.toString()

    /** What [write] wrote: when, and the channels. */
    internal fun parse(json: String): Pair<Long, List<LiveNowSaved>> {
        val root = JSONObject(json)
        val channels = root.optJSONArray("channels") ?: JSONArray()
        val items = (0 until channels.length()).mapNotNull { index ->
            val o = channels.optJSONObject(index) ?: return@mapNotNull null
            val url = o.optString("u").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val headers = o.optJSONObject("h")
            val schedule = o.optJSONArray("s") ?: JSONArray()
            LiveNowSaved(
                channel = LiveTvChannel(
                    id = url,
                    name = o.optString("n"),
                    streamUrl = url,
                    logoUrl = o.optString("l").takeIf(String::isNotBlank),
                    group = o.optString("g"),
                    guideKey = o.optString("k"),
                    headers = headers?.keys()?.asSequence()?.associateWith { headers.optString(it) }.orEmpty(),
                ),
                programmes = (0 until schedule.length()).mapNotNull { at ->
                    val p = schedule.optJSONObject(at) ?: return@mapNotNull null
                    LiveTvProgramme(
                        title = p.optString("t"),
                        startEpochMs = p.optLong("a"),
                        stopEpochMs = p.optLong("z"),
                        description = p.optString("d").takeIf(String::isNotBlank),
                        image = p.optString("i").takeIf(String::isNotBlank),
                    )
                },
                canPreview = o.optBoolean("p", true),
            )
        }
        return root.optLong("at") to items
    }

    private fun read(file: File, profileId: Int): Saved? = runCatching {
        if (!file.isFile) return null
        val (at, items) = parse(file.readText())
        Saved(profileId, at, items)
    }.onFailure { Log.w(TAG, "read failed", it) }.getOrNull()
}
