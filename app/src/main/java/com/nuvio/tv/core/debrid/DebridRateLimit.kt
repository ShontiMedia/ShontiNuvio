package com.nuvio.tv.core.debrid

import kotlinx.coroutines.delay
import retrofit2.Response

/**
 * A debrid service that answers "too many requests" (429) usually works again within seconds. [call] is
 * repeated up to twice after a short wait, instead of failing the source at once. When the service itself asks
 * for a longer wait than [MAX_WAIT_MS], the answer is returned as it is, so that the next source is tried.
 */
internal suspend fun <T> retryWhenRateLimited(call: suspend () -> Response<T>): Response<T> {
    var response = call()
    for (defaultWaitMs in DEFAULT_WAITS_MS) {
        if (response.code() != TOO_MANY_REQUESTS) return response
        val askedMs = response.headers()["Retry-After"]?.trim()?.toLongOrNull()?.coerceIn(0L, 86_400L)?.times(1_000L)
        if (askedMs != null && askedMs > MAX_WAIT_MS) return response
        delay(maxOf(askedMs ?: 0L, defaultWaitMs))
        response = call()
    }
    return response
}

private const val TOO_MANY_REQUESTS = 429
private const val MAX_WAIT_MS = 6_000L
private val DEFAULT_WAITS_MS = longArrayOf(1_500L, 3_500L)
