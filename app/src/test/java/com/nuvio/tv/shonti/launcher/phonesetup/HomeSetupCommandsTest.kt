package com.nuvio.tv.shonti.launcher.phonesetup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSetupCommandsTest {
    private val pkg = "com.shontinuvio.app"
    private val cls = "com.nuvio.tv.shonti.launcher.ShontiLauncherService"

    @Test fun `empty or null list gets only our service`() {
        listOf(null, "", "null", "null\n").forEach { assertEquals("$pkg/$cls", HomeSetupCommands.withService(it, pkg, cls)) }
    }

    @Test fun `other services are kept and ours is not doubled`() {
        val other = "com.other.app/.Reader"
        assertEquals("$other:$pkg/$cls", HomeSetupCommands.withService("$other\n", pkg, cls))
        assertEquals("$other:$pkg/$cls", HomeSetupCommands.withService("$pkg/$cls:$other", pkg, cls))
        assertEquals("a.b/a.b.C", HomeSetupCommands.withService("a.b/.C", "a.b", "a.b.C"))
    }

    @Test fun `taking ours out leaves the others`() {
        assertEquals("com.other.app/.Reader", HomeSetupCommands.withoutService("$pkg/$cls:com.other.app/.Reader", pkg, cls))
        assertEquals(null, HomeSetupCommands.withoutService("$pkg/$cls", pkg, cls))
    }

    @Test fun `an error text never reaches the next command`() {
        assertEquals("$pkg/$cls", HomeSetupCommands.withService("cmd: Can't find service; rm x", pkg, cls))
    }

    @Test fun `only six digits are a code`() {
        assertTrue(HomeSetupCommands.isPairingCode("012345"))
        listOf("12345", "1234567", "12a456", "", "123456\n1").forEach { assertFalse(HomeSetupCommands.isPairingCode(it)) }
    }

    @Test fun `page texts cannot break out of the script`() {
        val html = HomePhoneSetupPage.page("he", true, "a<b", "i", mapOf("go" to "</script><b>\"x\""))
        assertTrue(html.contains("dir=\"rtl\"") && html.contains("a&lt;b"))
        assertFalse(html.contains("</script><b>"))
    }
}
