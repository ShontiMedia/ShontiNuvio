package com.nuvio.tv.features.telegram

import com.nuvio.tv.BuildConfig

/** Telegram API credentials come from the build (CI secrets). Without them the feature stays hidden. */
object TelegramConfig {
    val API_ID: Int get() = BuildConfig.TELEGRAM_API_ID.trim().toIntOrNull() ?: 0
    val API_HASH: String get() = BuildConfig.TELEGRAM_API_HASH.trim()
    val isConfigured: Boolean get() = API_ID > 0 && API_HASH.isNotEmpty()
}
