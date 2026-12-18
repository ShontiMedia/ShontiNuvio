package com.nuvio.app.features.streams

internal expect object StreamLinkCacheStorage {
    fun loadEntry(hashedKey: String): String?
    fun saveEntry(hashedKey: String, payload: String)
    fun removeEntry(hashedKey: String)
    /** Removes kept links (every profile) whose save time, read by [savedAt], is before [cutoffMs]. */
    fun pruneOlderThan(cutoffMs: Long, savedAt: (String) -> Long?)
}
