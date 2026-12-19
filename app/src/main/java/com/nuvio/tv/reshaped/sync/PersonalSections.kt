package com.nuvio.tv.reshaped.sync

import com.google.gson.Gson
import com.nuvio.tv.domain.model.SavedLibraryItem
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.domain.model.librarySyncIdentity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** An add-on the viewer installed themselves. */
internal data class PersonalAddon(val enabled: Boolean, val name: String?)

/**
 * What one profile keeps only on this device. A null part is one that must not sync now (a tracking
 * service holds it, or the profile shows the main profile's add-ons).
 */
internal data class PersonalData(
    val library: Map<String, SavedLibraryItem>? = null,
    val progress: Map<String, WatchProgress>? = null,
    val watched: Map<String, WatchedItem>? = null,
    val addons: Map<String, PersonalAddon>? = null,
)

/** What a round brings in: only what differs from this device, so nothing else is written. */
internal data class PersonalChanges(
    val libraryAdded: List<SavedLibraryItem> = emptyList(),
    /** Already here, with a status (watching, completed...) set later on another device. */
    val libraryStatusChanged: List<SavedLibraryItem> = emptyList(),
    val libraryRemoved: List<SavedLibraryItem> = emptyList(),
    val progressChanged: Map<String, WatchProgress> = emptyMap(),
    val progressRemoved: List<String> = emptyList(),
    val watchedAdded: List<WatchedItem> = emptyList(),
    val watchedRemoved: List<WatchedItem> = emptyList(),
    val addonsChanged: Map<String, PersonalAddon> = emptyMap(),
    val addonsRemoved: List<String> = emptyList(),
)

/**
 * ShontiNuvio: the library, watch progress, watched marks and own add-ons of a viewer without a Nuvio
 * account, as sections of the synced file. With a Nuvio account these sync there, never here.
 *
 * A section is "joined" once this device has synced it. Until then (a new install, or after a Nuvio
 * account or a tracking service held the data for a while) what the device lacks is never taken as
 * deleted: both sides are put together.
 */
internal object PersonalSections {
    private const val PREFIX = "personal/"
    private val gson = Gson()

    fun isPersonal(section: String) = section.startsWith(PREFIX)
    fun library(p: Int) = "$PREFIX$p/library"
    fun progress(p: Int) = "$PREFIX$p/progress"
    fun watched(p: Int) = "$PREFIX$p/watched"
    fun addons(p: Int) = "$PREFIX$p/addons"

    fun libraryKey(item: SavedLibraryItem) = librarySyncIdentity(item.id, item.type)
    fun watchedKey(item: WatchedItem) =
        if (item.season != null && item.episode != null) "${item.contentId}_s${item.season}e${item.episode}" else item.contentId

    /**
     * [data] as sections. An entry that says the same as the one in [base] is sent exactly as it is
     * there: each device keeps its own artwork and names, and those alone must never count as an edit
     * (two devices would keep replacing each other's). One this version cannot read stays in the file: it is
     * not here because it could not be, not because the viewer removed it.
     */
    fun toSections(profileId: Int, data: PersonalData, base: SyncSections): Map<String, Map<String, JsonElement>> {
        val result = HashMap<String, Map<String, JsonElement>>()
        fun <T> put(
            section: String, values: Map<String, T>?, encode: (T) -> JsonElement,
            decode: (JsonObject) -> T?, same: (T, JsonObject) -> Boolean,
        ) {
            if (values == null) return
            val known = SyncDoc.values(base, section)
            val unreadable = known.filter { (key, raw) ->
                key !in values && (raw as? JsonObject)?.let { runCatching { decode(it) }.getOrNull() } == null
            }
            result[section] = unreadable + values.mapValues { (key, value) ->
                (known[key] as? JsonObject)?.takeIf { same(value, it) } ?: encode(value)
            }
        }
        put(library(profileId), data.library, ::json, ::decodeLibrary) { value, known ->
            value.statusUpdatedAt == (known.long("statusUpdatedAt") ?: 0L)
        }
        put(progress(profileId), data.progress, ::json, ::decodeProgress) { value, known ->
            value.lastWatched == known.long("lastWatched") && value.position == (known.long("position") ?: 0L) &&
                value.duration == (known.long("duration") ?: 0L)
        }
        put(watched(profileId), data.watched, ::json, ::decodeWatched) { _, _ -> true }
        put(addons(profileId), data.addons, ::addonJson, { it.toAddon() }) { value, known -> value == known.toAddon() }
        return result
    }

    /**
     * [local] made ready to merge with [remote]. Of two positions in the same video the later watch wins,
     * and of two statuses of the same title the one set later, whenever each device happened to sync. In a section not in [joined], what this device has is kept
     * even when the file says it was deleted once; add-ons are the exception, as a new install always
     * starts with some the viewer may have removed.
     */
    fun settle(local: SyncSections, remote: SyncSections, sections: Set<String>, joined: Set<String>, now: Long): SyncSections {
        val result = local.toMutableMap()
        sections.forEach { name ->
            val theirs = remote[name] ?: return@forEach
            val mine = result[name] ?: return@forEach
            result[name] = mine.mapValues { (key, entry) ->
                val other = theirs[key] ?: return@mapValues entry
                val value = entry.value ?: return@mapValues entry
                val changedAt = when {
                    name.endsWith("/progress") -> "lastWatched"
                    name.endsWith("/library") -> "statusUpdatedAt"
                    else -> null
                }
                val otherValue = other.value
                when {
                    otherValue == null ->
                        if (name !in joined && !name.endsWith("/addons")) SyncEntry(value, now) else entry
                    changedAt == null || value == otherValue -> entry
                    time(value, changedAt) > time(otherValue, changedAt) -> SyncEntry(value, now)
                    time(value, changedAt) < time(otherValue, changedAt) -> other
                    else -> entry
                }
            }
        }
        return result
    }

    private fun time(value: JsonElement, field: String): Long = (value as? JsonObject)?.long(field) ?: 0L

    /** What [merged] has that this device ([data]) does not. Only a deletion in the file removes anything. */
    fun changes(profileId: Int, data: PersonalData, merged: SyncSections): PersonalChanges {
        fun <T> added(section: String, mine: Map<String, T>?, decode: (JsonObject) -> T?, newer: (T, T) -> Boolean): Map<String, T> =
            if (mine == null) emptyMap() else buildMap {
                SyncDoc.values(merged, section).forEach { (key, raw) ->
                    val value = (raw as? JsonObject)?.let { runCatching { decode(it) }.getOrNull() } ?: return@forEach
                    val own = mine[key]
                    if (own == null || newer(value, own)) put(key, value)
                }
            }
        fun <T> removed(section: String, mine: Map<String, T>?): Map<String, T> =
            if (mine == null) emptyMap() else mine.filterKeys { key -> merged[section]?.get(key)?.let { it.value == null } == true }

        val (statuses, newTitles) = added(library(profileId), data.library, ::decodeLibrary) { file, own ->
            file.status != null && file.statusUpdatedAt > own.statusUpdatedAt
        }.entries.partition { data.library?.containsKey(it.key) == true }
        return PersonalChanges(
            libraryAdded = newTitles.map { it.value },
            libraryStatusChanged = statuses.map { it.value },
            libraryRemoved = removed(library(profileId), data.library).values.toList(),
            progressChanged = added(progress(profileId), data.progress, ::decodeProgress) { file, own -> file.lastWatched > own.lastWatched },
            progressRemoved = removed(progress(profileId), data.progress).keys.toList(),
            watchedAdded = added(watched(profileId), data.watched, ::decodeWatched) { _, _ -> false }.values.toList(),
            watchedRemoved = removed(watched(profileId), data.watched).values.toList(),
            addonsChanged = added(addons(profileId), data.addons, { it.toAddon() }) { file, own -> file != own },
            addonsRemoved = removed(addons(profileId), data.addons).keys.toList(),
        )
    }

    private fun json(value: Any): JsonElement = Json.parseToJsonElement(gson.toJson(value))

    // Gson leaves a field the file lacks null even where Kotlin says it cannot be: such an entry is skipped.
    private fun decodeLibrary(value: JsonObject): SavedLibraryItem? =
        value.takeIf { it.has("id") && it.has("type") && it.has("name") && it.has("posterShape") && it["genres"] != null }
            ?.let { gson.fromJson(it.toString(), SavedLibraryItem::class.java) }

    private fun decodeProgress(value: JsonObject): WatchProgress? {
        if (!value.has("contentId") || !value.has("contentType") || !value.has("videoId") || value.long("lastWatched") == null) return null
        val whole = JsonObject(
            mapOf(
                "name" to JsonPrimitive(""),
                "source" to JsonPrimitive(WatchProgress.SOURCE_LOCAL),
                "excludedNextUpSeasons" to Json.parseToJsonElement("[]"),
            ) + value
        )
        return gson.fromJson(whole.toString(), WatchProgress::class.java)
    }

    private fun decodeWatched(value: JsonObject): WatchedItem? =
        value.takeIf { it.has("contentId") && it.has("contentType") && it.has("title") && it.long("watchedAt") != null }
            ?.let { gson.fromJson(it.toString(), WatchedItem::class.java) }

    private fun addonJson(addon: PersonalAddon): JsonElement = buildJsonObject {
        put("on", addon.enabled)
        addon.name?.let { put("name", it) }
    }

    private fun JsonObject.toAddon() = PersonalAddon(
        enabled = (this["on"] as? JsonPrimitive)?.booleanOrNull ?: true,
        name = (this["name"] as? JsonPrimitive)?.contentOrNull,
    )

    private fun JsonObject.has(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull != null
    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
}
