package com.nuvio.app.features.telegram

import kotlin.test.Test
import kotlin.test.assertEquals

class TelegramRefusalTest {
    @Test
    fun waitIsReadInWholeMinutes() {
        assertEquals(9, telegramWaitMinutes("Too Many Requests: retry after 540"))
        assertEquals(1, telegramWaitMinutes("FLOOD_WAIT_12"))
        assertEquals(null, telegramWaitMinutes("PASSWORD_HASH_INVALID"))
    }
}
