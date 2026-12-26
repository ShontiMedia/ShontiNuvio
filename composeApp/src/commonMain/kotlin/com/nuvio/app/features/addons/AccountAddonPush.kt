package com.nuvio.app.features.addons

/**
 * Shonti: a push replaces the account's whole add-on list, so a phone that never got to read that list (a failed first
 * sync) would wipe it with its own add-ons. Until it was read, the [account]'s add-ons go first, exactly as they are,
 * and only what the user added on this phone comes after them; [builtIn] is what the Shonti build put here by itself.
 */
internal fun <T> accountAddonsFirst(
    account: List<T>,
    local: List<T>,
    builtIn: Collection<String>,
    url: (T) -> String,
): List<T> {
    if (account.isEmpty()) return local
    val known = (builtIn + account.map(url)).mapTo(mutableSetOf()) { it.lowercase() }
    return account + local.filter { known.add(url(it).lowercase()) }
}

/** The profiles whose add-on list was read from the account [userId] on this phone, kept as one small text. */
internal data class AccountListsRead(val userId: String, val profileIds: Set<Int>) {
    fun saved(): String = "$userId|${profileIds.sorted().joinToString(",")}"

    companion object {
        /** Marks of another account don't count. */
        fun restore(saved: String?, userId: String): AccountListsRead {
            val profiles = saved?.takeIf { it.substringBefore('|') == userId }?.substringAfter('|', "").orEmpty()
            return AccountListsRead(userId, profiles.split(',').mapNotNull(String::toIntOrNull).toSet())
        }
    }
}
