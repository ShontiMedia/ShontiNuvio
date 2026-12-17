package com.nuvio.tv.shonti.queue

import android.content.Context
import com.nuvio.tv.core.profile.ProfileManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One title or episode waiting in the playback queue ("נגן הבא" / "הוסף לתור"). */
data class QueueEntry(
    val id: String = UUID.randomUUID().toString(),
    val type: String,
    val contentId: String,
    val videoId: String,
    val title: String,
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val year: String? = null,
    val contentLanguage: String? = null,
) {
    val isEpisode: Boolean get() = season != null && episode != null

    fun sameItem(other: QueueEntry): Boolean =
        contentId == other.contentId && videoId == other.videoId && season == other.season && episode == other.episode

    internal fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("type", type); put("contentId", contentId); put("videoId", videoId); put("title", title)
        poster?.let { put("poster", it) }; backdrop?.let { put("backdrop", it) }; logo?.let { put("logo", it) }
        season?.let { put("season", it) }; episode?.let { put("episode", it) }
        episodeTitle?.let { put("episodeTitle", it) }; year?.let { put("year", it) }
        contentLanguage?.let { put("contentLanguage", it) }
    }

    internal companion object {
        fun fromJson(o: JSONObject): QueueEntry? = runCatching {
            QueueEntry(
                id = o.getString("id"),
                type = o.getString("type"),
                contentId = o.getString("contentId"),
                videoId = o.getString("videoId"),
                title = o.optString("title"),
                poster = o.optStringOrNull("poster"),
                backdrop = o.optStringOrNull("backdrop"),
                logo = o.optStringOrNull("logo"),
                season = if (o.has("season")) o.getInt("season") else null,
                episode = if (o.has("episode")) o.getInt("episode") else null,
                episodeTitle = o.optStringOrNull("episodeTitle"),
                year = o.optStringOrNull("year"),
                contentLanguage = o.optStringOrNull("contentLanguage"),
            )
        }.getOrNull()

        private fun JSONObject.optStringOrNull(key: String): String? =
            if (has(key) && !isNull(key)) getString(key).takeIf { it.isNotBlank() } else null
    }
}

/**
 * Playback queue, idea from Nuvio ReSeq (owner pick 2026-12-17), written small for our app.
 *
 * - Per profile, kept on the device (SharedPreferences).
 * - When a video ends naturally and the queue holds items, the next item plays (it comes before the
 *   next episode of the current series).
 * - Leaving the player with Back "parks" the queue: nothing more plays on its own until the user
 *   presses "Start queue" in Library, or adds another item.
 */
object ShontiPlayQueue {
    const val MAX_ENTRIES = 200
    private const val PREFS = "shonti_play_queue"

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface QueueEntryPoint {
        fun profileManager(): ProfileManager
    }

    private val _entries = MutableStateFlow<List<QueueEntry>>(emptyList())
    val entries: StateFlow<List<QueueEntry>> = _entries.asStateFlow()

    private val _parked = MutableStateFlow(false)
    val parked: StateFlow<Boolean> = _parked.asStateFlow()

    private val _launches = MutableSharedFlow<QueueEntry>(extraBufferCapacity = 4)
    /** Collected by [ShontiPlayQueueNavigator], which opens the sources screen of each item. */
    val launches: SharedFlow<QueueEntry> = _launches.asSharedFlow()

    private var loadedProfile: Int? = null

    private fun profileId(context: Context): Int = runCatching {
        EntryPointAccessors.fromApplication(context.applicationContext, QueueEntryPoint::class.java)
            .profileManager().activeProfileId.value
    }.getOrDefault(1)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun ensureLoaded(context: Context) {
        val profile = profileId(context)
        if (loadedProfile == profile) return
        loadedProfile = profile
        val p = prefs(context)
        val raw = p.getString("entries_$profile", null)
        val list = runCatching {
            val arr = JSONArray(raw ?: "[]")
            (0 until arr.length()).mapNotNull { QueueEntry.fromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        _entries.value = list
        _parked.value = p.getBoolean("parked_$profile", false)
    }

    @Synchronized
    private fun save(context: Context, entries: List<QueueEntry>, parked: Boolean) {
        val profile = loadedProfile ?: profileId(context).also { loadedProfile = it }
        _entries.value = entries
        _parked.value = parked && entries.isNotEmpty()
        val arr = JSONArray().apply { entries.forEach { put(it.toJson()) } }
        prefs(context).edit()
            .putString("entries_$profile", arr.toString())
            .putBoolean("parked_$profile", _parked.value)
            .apply()
    }

    /** [next] = "Play next" (front of the queue); otherwise "Add to queue" (end). Returns false when full. */
    fun add(context: Context, entry: QueueEntry, next: Boolean): Boolean {
        ensureLoaded(context)
        val rest = _entries.value.filterNot { it.sameItem(entry) }
        if (rest.size >= MAX_ENTRIES) return false
        // Adding means the user wants the queue to run again.
        save(context, if (next) listOf(entry) + rest else rest + entry, parked = false)
        return true
    }

    fun remove(context: Context, id: String) {
        ensureLoaded(context)
        save(context, _entries.value.filterNot { it.id == id }, _parked.value)
    }

    /** [delta] -1 = up, +1 = down. */
    fun move(context: Context, id: String, delta: Int) {
        ensureLoaded(context)
        val list = _entries.value.toMutableList()
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return
        val to = (from + delta).coerceIn(0, list.lastIndex)
        if (to == from) return
        list.add(to, list.removeAt(from))
        save(context, list, _parked.value)
    }

    fun clear(context: Context) {
        ensureLoaded(context)
        save(context, emptyList(), parked = false)
    }

    /** True when the end of the current video should start the next queue item. */
    fun hasActiveNext(context: Context): Boolean {
        ensureLoaded(context)
        return !_parked.value && _entries.value.isNotEmpty()
    }

    /** The user left the player on purpose: stop moving through the queue for now. */
    fun park(context: Context) {
        ensureLoaded(context)
        if (_entries.value.isNotEmpty() && !_parked.value) save(context, _entries.value, parked = true)
    }

    /** "Start queue" / "Resume queue". */
    fun start(context: Context): Boolean {
        ensureLoaded(context)
        if (_entries.value.isEmpty()) return false
        save(context, _entries.value, parked = false)
        return playNext(context)
    }

    /** Takes the first item off the queue and opens it. */
    fun playNext(context: Context): Boolean {
        ensureLoaded(context)
        val head = _entries.value.firstOrNull() ?: return false
        save(context, _entries.value.drop(1), _parked.value)
        return _launches.tryEmit(head)
    }

    /** Plays one item now (from the queue list), leaving the rest of the queue running after it. */
    fun playNow(context: Context, id: String): Boolean {
        ensureLoaded(context)
        val item = _entries.value.firstOrNull { it.id == id } ?: return false
        save(context, _entries.value.filterNot { it.id == id }, parked = false)
        return _launches.tryEmit(item)
    }
}
