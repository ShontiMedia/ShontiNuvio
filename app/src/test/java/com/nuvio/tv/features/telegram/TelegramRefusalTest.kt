package com.nuvio.tv.features.telegram

import org.junit.Assert.assertEquals
import org.junit.Test

class TelegramRefusalTest {
    @Test
    fun `telegram's refusals are told apart`() {
        assertEquals(TelegramRefusal.WrongPassword, TelegramRefusal.of("PASSWORD_HASH_INVALID"))
        assertEquals(TelegramRefusal.Wait(9), TelegramRefusal.of("Too Many Requests: retry after 540"))
        assertEquals(TelegramRefusal.Wait(1), TelegramRefusal.of("FLOOD_WAIT_12"))
        assertEquals(TelegramRefusal.Other("API_ID_INVALID"), TelegramRefusal.of("API_ID_INVALID"))
    }
}
