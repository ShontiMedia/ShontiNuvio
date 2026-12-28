package com.nuvio.tv.core.network

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class PublicOnlyRequestTest {

    @Test
    fun `a tagged request sends nothing to a local address, even behind a public name`() {
        val received = AtomicInteger()
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { socket ->
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    runCatching {
                        client.use {
                            if (it.getInputStream().bufferedReader().readLine() != null) received.incrementAndGet()
                            it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                    }
                }
            }
            val client = OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .dns { listOf(InetAddress.getByName("127.0.0.1")) }
                .addNetworkInterceptor(PublicOnlyRequest.interceptor)
                .build()
            val plain = Request.Builder().url("http://addon.example.com:${socket.localPort}/manifest.json").build()
            val tagged = plain.newBuilder().tag(PublicOnlyRequest::class.java, PublicOnlyRequest).build()

            val blocked = runCatching { client.newCall(tagged).execute() }.exceptionOrNull()
            assertTrue("$blocked", blocked is PublicOnlyRequest.LocalAddressException)
            assertEquals(0, received.get())

            client.newCall(plain).execute().use { assertEquals(200, it.code) }
            assertEquals(1, received.get())
        }
    }
}
