package com.nuvio.app.features.telegram

import com.nuvio.app.features.streams.StreamItem

internal expect object TelegramSourceResolver {
    /** The Telegram option exists in this build (Android, with the Telegram app id). */
    fun isSupported(): Boolean
    fun isEnabled(): Boolean
    suspend fun resolve(
        title: String,
        year: Int?,
        season: Int? = null,
        episode: Int? = null,
        localizedTitle: String? = null,
    ): List<StreamItem>
}
