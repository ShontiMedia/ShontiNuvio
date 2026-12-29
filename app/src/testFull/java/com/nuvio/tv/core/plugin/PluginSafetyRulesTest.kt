package com.nuvio.tv.core.plugin

import com.nuvio.tv.core.diagnostics.deviceLogText
import com.nuvio.tv.core.plugin.cloudstream.isPinnedCode
import com.nuvio.tv.core.plugin.cloudstream.securePluginUrl
import com.nuvio.tv.core.plugin.cloudstream.sha256Hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluginSafetyRulesTest {

    @Test
    fun `only the installed plugin file is loaded`() {
        val file = File.createTempFile("plugin", ".cs3")
        try {
            file.writeText("installed")
            val pinned = sha256Hex(file.readBytes())
            assertTrue(isPinnedCode(pinned, file))
            file.writeText("replaced")
            assertFalse(isPinnedCode(pinned, file))
            assertFalse(isPinnedCode(null, file))
        } finally {
            file.delete()
        }
        assertFalse(isPinnedCode("x", file))
    }

    @Test
    fun `plugins are downloaded over https only`() {
        assertEquals("https://a.example/p.cs3?x=1", securePluginUrl("https://a.example/p.cs3?x=1").toString())
        assertEquals("https://a.example/p.cs3", securePluginUrl("http://a.example/p.cs3").toString())
        assertNull(securePluginUrl("http://a.example:8080/p.cs3"))
        assertNull(securePluginUrl("file:///sdcard/p.cs3"))
    }

    @Test
    fun `the log keeps only the host of a link`() {
        assertEquals(
            "got https://api.example.com and (\"https://b.example\") ok",
            deviceLogText("got https://user:pw@api.example.com/KEY/stream?token=abc and (\"https://b.example/x\") ok")
        )
        assertEquals("", deviceLogText(null))
    }
}
