package com.nuvio.tv.core.sync

import kotlinx.serialization.Serializable

/** One add-on as the account stores it. */
@Serializable
internal data class AccountAddon(val url: String, val name: String? = null, val enabled: Boolean = true)

/** This device's list, and the account's as this device last knew it ([base], null when that was never kept). */
internal data class KnownAddonLists(
    val local: List<AccountAddon>,
    val base: List<AccountAddon>?,
    val readBy: String?,
    /** The user changed something here that didn't reach the account yet. */
    val unsent: Boolean,
)

/** What to send, and whether the account then holds exactly this device's list. */
internal data class AccountAddonPlan(val addons: List<AccountAddon>, val matchesLocal: Boolean)

/**
 * Shonti: a push replaces the account's whole add-on list, so a device that never got to read that list (a failed
 * first sync) would wipe it with its own starting add-ons. Until the list was read here once, the account's add-ons
 * go first, exactly as they are, and only what the user added on this device comes after them.
 * Later on only what changed here since the account was read is changed there ([merge]), so a change made on the
 * phone or on another TV in the meantime stays (idea of the official NuvioMobile fix bb4099922).
 */
internal object AccountAddonPush {
    private val STARTING_ADDONS = setOf("https://v3-cinemeta.strem.io", "https://opensubtitles-v3.strem.io")

    /**
     * [builtIn] are add-ons the app put here by itself (the Shonti build). [readAccount] throws when the account can't
     * be read: then nothing may be sent.
     */
    suspend fun plan(
        local: List<AccountAddon>,
        accountListRead: Boolean,
        builtIn: Collection<String>,
        base: List<AccountAddon>? = null,
        readAccount: suspend () -> List<AccountAddon>
    ): AccountAddonPlan {
        if (accountListRead && base == null) return AccountAddonPlan(local, matchesLocal = true)
        val account = readAccount()
        if (account.isEmpty()) return AccountAddonPlan(local, matchesLocal = true)
        if (accountListRead && base != null) {
            val merged = merge(base, local, account)
            return AccountAddonPlan(merged, matchesLocal = sameList(merged, local))
        }
        val known = (STARTING_ADDONS + builtIn + account.map { it.url }).mapTo(mutableSetOf(), ::key)
        val added = local.filter { known.add(key(it.url)) }
        return AccountAddonPlan(account + added, matchesLocal = false)
    }

    /** [remote] with what changed from [base] to [local]: added, removed, turned on or off, and moved add-ons. */
    fun merge(base: List<AccountAddon>, local: List<AccountAddon>, remote: List<AccountAddon>): List<AccountAddon> {
        val before = base.associateBy { key(it.url) }
        val here = local.associateBy { key(it.url) }
        val there = remote.mapTo(mutableSetOf()) { key(it.url) }
        val kept = remote.distinctBy { key(it.url) }
            .filter { key(it.url) !in before || key(it.url) in here }
            .map { addon ->
                val old = before[key(addon.url)]
                val new = here[key(addon.url)]
                if (old != null && new != null && old.enabled != new.enabled) addon.copy(enabled = new.enabled) else addon
            }
        val added = here.filterKeys { it !in before && it !in there }.values
        val unmoved = before.keys.filter { it in here } + here.keys.filter { it !in before }
        if (unmoved == here.keys.toList()) return kept + added

        // Moved here: this device's order, and what only the account has goes after the add-on it follows there.
        val found = (kept + added).associateBy { key(it.url) }
        val ordered = here.keys.mapNotNull { found[it] }.toMutableList()
        kept.forEachIndexed { index, addon ->
            if (key(addon.url) in here) return@forEachIndexed
            val previous = kept.getOrNull(index - 1)
            ordered.add(if (previous == null) 0 else ordered.indexOf(previous) + 1, addon)
        }
        return ordered
    }

    /** The same add-ons in the same order, on or off; their names don't count. */
    fun sameList(a: List<AccountAddon>, b: List<AccountAddon>): Boolean =
        a.map { key(it.url) to it.enabled } == b.map { key(it.url) to it.enabled }

    private fun key(url: String): String = canonicalAddonUrl(url).lowercase()
}

internal fun canonicalAddonUrl(url: String): String {
    val trimmed = url.trim().trimEnd('/')
    val queryStart = trimmed.indexOf('?')
    val path = if (queryStart >= 0) trimmed.substring(0, queryStart) else trimmed
    val query = if (queryStart >= 0) trimmed.substring(queryStart) else ""
    val cleanPath = if (path.endsWith("/manifest.json", ignoreCase = true)) {
        path.dropLast("/manifest.json".length).trimEnd('/')
    } else {
        path.trimEnd('/')
    }
    return cleanPath + query
}
