package com.nuvio.tv.core.network

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class PublicOnlyNetworkTest {

    private fun ip(text: String) = InetAddress.getByName(text)

    @Test
    fun `local addresses are recognised`() {
        listOf("127.0.0.1", "10.1.2.3", "192.168.1.1", "172.20.0.1", "169.254.0.1", "100.64.1.1", "0.0.0.0", "::1", "fd00::1", "fe80::1")
            .forEach { assertTrue(it, PublicOnlyNetwork.isLocalAddress(ip(it))) }
        listOf("8.8.8.8", "1.1.1.1", "2606:4700::1111")
            .forEach { assertFalse(it, PublicOnlyNetwork.isLocalAddress(ip(it))) }
    }

    @Test
    fun `a public name that resolves to a local address is refused`() {
        val dns = PublicOnlyNetwork.dns(Dns { listOf(ip("192.168.1.10")) })
        val thrown = runCatching { dns.lookup("rebind.example.com") }.exceptionOrNull()
        assertTrue(thrown is UnknownHostException)
    }

    @Test
    fun `local addresses are dropped from a mixed answer`() {
        val dns = PublicOnlyNetwork.dns(Dns { listOf(ip("10.0.0.1"), ip("8.8.8.8")) })
        assertEquals(listOf(ip("8.8.8.8")), dns.lookup("mixed.example.com"))
    }
}
