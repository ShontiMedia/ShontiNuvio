package com.nuvio.app.features.telegram

import com.nuvio.app.features.streams.StreamItem

/** Telegram (TDLib) is Android-only for now. */
internal actual object TelegramSourceResolver {
    actual fun isSupported(): Boolean = false

    actual fun isEnabled(): Boolean = false
    actual suspend fun resolve(
        title: String,
        year: Int?,
        season: Int?,
        episode: Int?,
        localizedTitle: String?,
    ): List<StreamItem> = emptyList()
}
