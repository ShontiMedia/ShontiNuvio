package com.nuvio.tv.core.sync

/** One add-on as the account stores it. */
internal data class AccountAddon(val url: String, val name: String? = null, val enabled: Boolean = true)

/** What to send, and whether the account then holds exactly this device's list. */
internal data class AccountAddonPlan(val addons: List<AccountAddon>, val matchesLocal: Boolean)

/**
 * Shonti: a push replaces the account's whole add-on list, so a device that never got to read that list (a failed
 * first sync) would wipe it with its own starting add-ons. Until the list was read here once, the account's add-ons
 * go first, exactly as they are, and only what the user added on this device comes after them.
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
        readAccount: suspend () -> List<AccountAddon>
    ): AccountAddonPlan {
        if (accountListRead) return AccountAddonPlan(local, matchesLocal = true)
        val account = readAccount()
        if (account.isEmpty()) return AccountAddonPlan(local, matchesLocal = true)
        val known = (STARTING_ADDONS + builtIn + account.map { it.url }).mapTo(mutableSetOf(), ::key)
        val added = local.filter { known.add(key(it.url)) }
        return AccountAddonPlan(account + added, matchesLocal = false)
    }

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
