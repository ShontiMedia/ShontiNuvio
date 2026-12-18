package com.nuvio.app.features.streams

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

actual object StreamLinkCacheStorage {
    actual fun loadEntry(hashedKey: String): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(hashedKey))

    actual fun saveEntry(hashedKey: String, payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of(hashedKey))
    }

    actual fun removeEntry(hashedKey: String) {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(ProfileScopedKey.of(hashedKey))
    }

    actual fun pruneOlderThan(cutoffMs: Long, savedAt: (String) -> Long?) {
        val defaults = NSUserDefaults.standardUserDefaults
        val old = defaults.dictionaryRepresentation().entries.mapNotNull { (key, value) ->
            val name = (key as? String)?.takeIf { it.startsWith("stream_link_") } ?: return@mapNotNull null
            val raw = value as? String ?: return@mapNotNull null
            val at = savedAt(raw) ?: return@mapNotNull null
            name.takeIf { at < cutoffMs }
        }
        old.forEach { defaults.removeObjectForKey(it) }
    }
}
