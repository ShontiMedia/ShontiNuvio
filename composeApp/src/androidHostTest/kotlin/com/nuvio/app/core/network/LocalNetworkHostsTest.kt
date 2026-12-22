package com.nuvio.app.core.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkHostsTest {

    @Test
    fun `local hosts pass`() {
        listOf(
            "localhost", "127.0.0.1", "10.0.0.5", "192.168.1.20", "172.16.0.1", "172.31.255.255",
            "169.254.1.1", "100.64.0.1", "nas.local", "server.lan", "box.home.arpa", "::1", "[::1]",
            "fd12:3456::1", "fe80::1%wlan0", "::ffff:192.168.1.2"
        ).forEach { assertTrue(it, LocalNetworkHosts.isLocal(it)) }
    }

    @Test
    fun `public hosts fail`() {
        listOf(
            "shonti-nuvio.dev", "8.8.8.8", "172.32.0.1", "192.169.1.1", "11.0.0.1", "100.128.0.1",
            "2001:db8::1", "fd1::1", "local", "evil.local.example.com", "10.0.0", "1.2.3.4.5", "", null
        ).forEach { assertFalse(it.toString(), LocalNetworkHosts.isLocal(it)) }
    }
}
