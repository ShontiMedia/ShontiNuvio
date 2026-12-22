package com.nuvio.app.core.network

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import javax.net.ssl.SSLHandshakeException

class LocalTlsFallbackTest {

    private fun failingChain(url: String) = object : Interceptor.Chain {
        private val req = Request.Builder().url(url).build()
        override fun request(): Request = req
        override fun proceed(request: Request): Response = throw SSLHandshakeException("bad cert")
        override fun connection(): okhttp3.Connection? = null
        override fun call(): okhttp3.Call = error("Not implemented")
        override fun connectTimeoutMillis(): Int = 1000
        override fun readTimeoutMillis(): Int = 1000
        override fun writeTimeoutMillis(): Int = 1000
        override fun withConnectTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit): Interceptor.Chain = this
        override fun withReadTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit): Interceptor.Chain = this
        override fun withWriteTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit): Interceptor.Chain = this
    }

    @Test
    fun `public addon host keeps the certificate error`() {
        var fallbackUsed = false
        val interceptor = LocalTlsFallback.interceptor { fallbackUsed = true; OkHttpClient() }
        val thrown = runCatching {
            interceptor.intercept(failingChain("https://addon.example.com/KEY/manifest.json"))
        }.exceptionOrNull()
        assertEquals("bad cert", thrown?.message)
        assertFalse(fallbackUsed)
    }

    @Test
    fun `credentials are removed before an unchecked retry`() {
        val request = Request.Builder().url("https://192.168.1.5/manifest.json")
            .header("Authorization", "Bearer x").header("Cookie", "a=b").header("Accept", "*/*").build()
        val stripped = with(LocalTlsFallback) { request.withoutCredentials() }
        assertEquals(null, stripped.header("Authorization"))
        assertEquals(null, stripped.header("Cookie"))
        assertEquals("*/*", stripped.header("Accept"))
    }
}
