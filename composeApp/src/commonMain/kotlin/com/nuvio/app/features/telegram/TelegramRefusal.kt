package com.nuvio.app.features.telegram

import com.nuvio.app.shonti.heEn

private val WAIT = Regex("""(?:retry after |FLOOD_WAIT_)(\d+)""", RegexOption.IGNORE_CASE)

/** The minutes Telegram asks to wait ("Too Many Requests: retry after 540"), or null. */
internal fun telegramWaitMinutes(message: String): Int? =
    WAIT.find(message)?.groupValues?.get(1)?.toLongOrNull()?.let { ((it + 59) / 60).coerceIn(1, Int.MAX_VALUE.toLong()).toInt() }

/** Telegram's refusal of a sign-in step in words; [message] is TDLib's, such as PASSWORD_HASH_INVALID. */
internal fun telegramRefusalText(message: String): String {
    val minutes = telegramWaitMinutes(message)
    return when {
        "PASSWORD_HASH_INVALID" in message -> heEn("הסיסמה שגויה. נסו שוב", "Wrong password. Try again")
        "PHONE_CODE_INVALID" in message -> heEn("הקוד שגוי. נסו שוב", "Wrong code. Try again")
        "PHONE_CODE_EXPIRED" in message -> heEn("פג תוקף הקוד", "The code has expired")
        "PHONE_NUMBER_INVALID" in message ->
            heEn("מספר הטלפון לא תקין. הזינו אותו עם קידומת מדינה", "The phone number is not valid. Enter it with the country code")
        minutes != null ->
            heEn("טלגרם מבקשת לחכות $minutes דק' לפני ניסיון נוסף", "Telegram asks you to wait $minutes min before trying again")
        else -> heEn("החיבור נכשל: $message", "Could not connect: $message")
    }
}
