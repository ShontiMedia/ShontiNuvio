package com.nuvio.tv.shonti.music

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Whether the internet can be reached right now: any answer from either address counts. */
internal object MusicNetwork {
    private val addresses = listOf("https://www.gstatic.com/generate_204", "https://cloudflare.com/cdn-cgi/trace")
    private val client by lazy { OkHttpClient.Builder().callTimeout(4_500, TimeUnit.MILLISECONDS).build() }

    suspend fun isInternetReachable(): Boolean = withContext(Dispatchers.IO) {
        addresses.any { address ->
            runCatching { client.newCall(Request.Builder().url(address).build()).execute().use { true } }.getOrDefault(false)
        }
    }
}
