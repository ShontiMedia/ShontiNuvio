package com.nuvio.app.features.addons

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One add-on as it is sent to the account. */
@Serializable
internal data class AddonPushItem(
    val url: String,
    val name: String = "",
    val enabled: Boolean = true,
    @SerialName("sort_order") val sortOrder: Int = 0,
)

/**
 * One change the user made to the add-ons on this phone. A push replaces the account's whole list, so the changes are
 * made on the list the account holds now; sending this phone's own copy would undo what another device changed since
 * (after the official NuvioMobile fix bb4099922). Each may be repeated without harm.
 */
@Serializable
internal sealed interface AddonEdit {
    @Serializable
    @SerialName("install")
    data class Install(val url: String, val name: String) : AddonEdit

    @Serializable
    @SerialName("remove")
    data class Remove(val url: String) : AddonEdit

    @Serializable
    @SerialName("enable")
    data class SetEnabled(val url: String, val enabled: Boolean) : AddonEdit

    /** Places [url] right before or [after] the add-on [anchor]. */
    @Serializable
    @SerialName("move")
    data class Move(val url: String, val anchor: String, val after: Boolean) : AddonEdit
}

internal fun List<AddonPushItem>.withEdits(edits: List<AddonEdit>): List<AddonPushItem> {
    val items = toMutableList()
    for (edit in edits) {
        when (edit) {
            is AddonEdit.Install -> if (items.none { it.url == edit.url }) items.add(AddonPushItem(edit.url, edit.name))
            is AddonEdit.Remove -> items.removeAll { it.url == edit.url }
            is AddonEdit.SetEnabled -> {
                val index = items.indexOfFirst { it.url == edit.url }
                if (index >= 0) items[index] = items[index].copy(enabled = edit.enabled)
            }
            is AddonEdit.Move -> {
                val from = items.indexOfFirst { it.url == edit.url }
                if (from < 0 || edit.url == edit.anchor || items.none { it.url == edit.anchor }) continue
                val moving = items.removeAt(from)
                val anchor = items.indexOfFirst { it.url == edit.anchor }
                items.add(if (edit.after) anchor + 1 else anchor, moving)
            }
        }
    }
    return items.mapIndexed { index, item -> item.copy(sortOrder = index) }
}

/** The changes not yet in the account, per profile. Saved, so a change made without internet is sent later. */
internal class PendingAddonEdits(private val load: () -> String?, private val save: (String?) -> Unit) {
    @Serializable
    private data class Saved(val userId: String, val byProfile: Map<Int, List<AddonEdit>>)

    private val lock = SynchronizedObject()

    fun of(profileId: Int, userId: String?): List<AddonEdit> = synchronized(lock) {
        read(userId)[profileId].orEmpty()
    }

    fun add(profileId: Int, userId: String, edit: AddonEdit) = synchronized(lock) {
        val all = read(userId)
        write(userId, all + (profileId to all[profileId].orEmpty() + edit))
    }

    /** The first [count] are in the account now; what was changed meanwhile stays. */
    fun sent(profileId: Int, userId: String, count: Int) = synchronized(lock) {
        if (count <= 0) return@synchronized
        val all = read(userId)
        write(userId, all + (profileId to all[profileId].orEmpty().drop(count)))
    }

    fun clear() = synchronized(lock) { save(null) }

    /** Changes made in another account don't count. */
    private fun read(userId: String?): Map<Int, List<AddonEdit>> {
        val saved = load()?.let { text -> runCatching { json.decodeFromString<Saved>(text) }.getOrNull() }
        return saved?.takeIf { it.userId == userId }?.byProfile.orEmpty()
    }

    private fun write(userId: String, byProfile: Map<Int, List<AddonEdit>>) {
        val left = byProfile.filterValues { it.isNotEmpty() }
        save(if (left.isEmpty()) null else json.encodeToString(Saved(userId, left)))
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
