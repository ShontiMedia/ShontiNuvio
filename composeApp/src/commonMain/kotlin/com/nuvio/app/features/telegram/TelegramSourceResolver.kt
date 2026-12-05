package com.nuvio.app.features.telegram

import com.nuvio.app.features.streams.StreamItem

internal expect object TelegramSourceResolver {
    /** The Telegram option exists in this build (Android, with the Telegram app id). */
    fun isSupported(): Boolean
    fun isEnabled(): Boolean
    /**
     * ShontiNuvio: a link to this device's Telegram server (http://127.0.0.1:PORT/file/ID or /tglive/...) made
     * in an earlier launch, or before iPhone suspended the app, points at a port nobody listens on any more
     * ("Connection refused"). Returns the same link on the server that runs now (started if needed); other
     * links come back unchanged.
     */
    fun playbackUrl(url: String): String
    suspend fun resolve(
        title: String,
        year: Int?,
        season: Int? = null,
        episode: Int? = null,
        localizedTitle: String? = null,
    ): List<StreamItem>
}
