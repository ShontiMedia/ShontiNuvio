package com.nuvio.tv.core.debrid

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class DebridRateLimitTest {
    @Test
    fun `waits and tries again after too many requests`() = runTest {
        var calls = 0
        val response = retryWhenRateLimited { if (++calls == 1) failure(429) else Response.success("ok") }
        assertEquals("ok", response.body())
        assertEquals(2, calls)
        assertEquals(1_500L, currentTime)
    }

    @Test
    fun `gives up after two more tries`() = runTest {
        var calls = 0
        val response = retryWhenRateLimited { calls++; failure(429) }
        assertEquals(429, response.code())
        assertEquals(3, calls)
        assertEquals(5_000L, currentTime)
    }

    @Test
    fun `follows the wait the service asks for, unless it is too long`() = runTest {
        var calls = 0
        retryWhenRateLimited { if (++calls == 1) failure(429, "4") else Response.success("ok") }
        assertEquals(4_000L, currentTime)

        calls = 0
        val response = retryWhenRateLimited { calls++; failure(429, "60") }
        assertEquals(429, response.code())
        assertEquals(1, calls)
        assertEquals(4_000L, currentTime)
    }

    @Test
    fun `other failures are returned at once`() = runTest {
        var calls = 0
        assertEquals(500, retryWhenRateLimited { calls++; failure(500) }.code())
        assertEquals(1, calls)
        assertEquals(0L, currentTime)
    }

    private fun failure(code: Int, retryAfter: String? = null): Response<String> = Response.error(
        "{}".toResponseBody("application/json".toMediaType()),
        okhttp3.Response.Builder()
            .code(code)
            .message("failure")
            .protocol(Protocol.HTTP_1_1)
            .request(Request.Builder().url("https://example.com/").build())
            .apply { retryAfter?.let { header("Retry-After", it) } }
            .build()
    )
}
