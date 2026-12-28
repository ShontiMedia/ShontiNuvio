package com.nuvio.tv.shonti

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.nuvio.tv.shonti.ShontiConnectionsBackup.DEBRID
import com.nuvio.tv.shonti.ShontiConnectionsBackup.GEMINI
import com.nuvio.tv.shonti.ShontiConnectionsBackup.mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ShontiConnectionsBackupTest {
    private fun backup(): JsonObject =
        JsonParser.parseString("""{"trakt":{"access_token":"t"},"shonti_debrid":"link","gemini_token":"app1"}""").asJsonObject

    private fun restore(backup: JsonObject, slot: String, current: String? = null, off: Set<String> = emptySet(), gone: Set<String> = emptySet()) =
        ShontiConnectionsBackup.toRestore(backup, slot, current, off, gone)

    @Test
    fun `a disconnected debrid leaves the backup and nothing else does`() {
        val cleaned = ShontiConnectionsBackup.without(backup(), setOf(mark(DEBRID, "link")))
        assertEquals(setOf("trakt", "gemini_token"), cleaned.keySet())
    }

    @Test
    fun `a disconnected slot is not filled again after a restart or a profile switch`() {
        assertNull(restore(backup(), DEBRID, off = setOf(DEBRID), gone = setOf(mark(DEBRID, "link"))))
        assertEquals("app1", restore(backup(), GEMINI, off = setOf(DEBRID)))
    }

    @Test
    fun `a new device is filled from the backup`() {
        assertEquals("link", restore(backup(), DEBRID))
        assertEquals("app1", restore(backup(), GEMINI))
    }

    @Test
    fun `a connection this TV holds is never replaced`() {
        assertNull(restore(backup(), DEBRID, current = "mine"))
    }

    @Test
    fun `a newer link from another device stays in the backup`() {
        val newer = backup()
        assertSame(newer, ShontiConnectionsBackup.without(newer, setOf(mark(DEBRID, "older"), mark(GEMINI, "app0"))))
    }

    @Test
    fun `a Gemini key deleted on another device goes, one linked there later still arrives`() {
        val gone = setOf(mark(GEMINI, "app1"))
        assertNull(restore(backup(), GEMINI, gone = gone))
        assertFalse(ShontiConnectionsBackup.without(backup(), gone).has(GEMINI))
        assertEquals("app2", restore(backup().apply { addProperty(GEMINI, "app2") }, GEMINI, gone = gone))
    }
}
