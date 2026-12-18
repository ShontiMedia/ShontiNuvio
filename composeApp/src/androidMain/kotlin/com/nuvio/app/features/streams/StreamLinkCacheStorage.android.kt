package com.nuvio.app.features.streams

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

actual object StreamLinkCacheStorage {
    private const val preferencesName = "nuvio_stream_link_cache"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadEntry(hashedKey: String): String? =
        preferences?.getString(ProfileScopedKey.of(hashedKey), null)

    actual fun saveEntry(hashedKey: String, payload: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(hashedKey), payload)
            ?.apply()
    }

    actual fun removeEntry(hashedKey: String) {
        preferences
            ?.edit()
            ?.remove(ProfileScopedKey.of(hashedKey))
            ?.apply()
    }

    actual fun pruneOlderThan(cutoffMs: Long, savedAt: (String) -> Long?) {
        val prefs = preferences ?: return
        val old = prefs.all.mapNotNull { (key, value) ->
            val raw = (value as? String)?.takeIf { key.startsWith("stream_link_") } ?: return@mapNotNull null
            val at = savedAt(raw) ?: return@mapNotNull null
            key.takeIf { at < cutoffMs }
        }
        if (old.isEmpty()) return
        prefs.edit().apply { old.forEach(::remove) }.apply()
    }
}
