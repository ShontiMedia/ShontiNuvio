package com.nuvio.tv.features.telegram

/** Why Telegram refused a sign-in step, read from TDLib's message ("PASSWORD_HASH_INVALID", "Too Many Requests: retry after 540"). */
sealed interface TelegramRefusal {
    data object WrongPassword : TelegramRefusal
    data class Wait(val minutes: Int) : TelegramRefusal
    data class Other(val message: String) : TelegramRefusal

    companion object {
        private val WAIT = Regex("""(?:retry after |FLOOD_WAIT_)(\d+)""", RegexOption.IGNORE_CASE)

        fun of(message: String): TelegramRefusal {
            val seconds = WAIT.find(message)?.groupValues?.get(1)?.toLongOrNull()
            return when {
                "PASSWORD_HASH_INVALID" in message -> WrongPassword
                seconds != null -> Wait(((seconds + 59) / 60).coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
                else -> Other(message)
            }
        }
    }
}
