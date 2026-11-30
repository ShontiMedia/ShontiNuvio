package com.nuvio.app.features.telegram

/**
 * ShontiNuvio: the Telegram app id comes from the build (repository secrets TELEGRAM_API_ID / TELEGRAM_API_HASH,
 * written into local.properties by CI). Without them the Telegram option stays hidden.
 */
object TelegramConfig {
    val API_ID: Int get() = TelegramBuildConfig.API_ID
    val API_HASH: String get() = TelegramBuildConfig.API_HASH
    val isConfigured: Boolean get() = API_ID != 0 && API_HASH.isNotBlank()
}
