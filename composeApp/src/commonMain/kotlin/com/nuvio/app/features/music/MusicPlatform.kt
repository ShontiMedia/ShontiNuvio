package com.nuvio.app.features.music

import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.shonti.ShontiStorage
import io.ktor.http.encodeURLParameter

/** This app's own network and settings, for the music code that is the same on the TV and the phone. */
internal object MusicPlatform {
    /** A Real-Debrid account's list can hold thousands of torrents. */
    private const val MAX_BODY_BYTES = 8 * 1024 * 1024

    fun readSetting(key: String): String? = ShontiStorage.getString(key)?.takeIf { it.isNotEmpty() }

    fun writeSetting(key: String, value: String) = ShontiStorage.putString(key, value)

    fun encode(text: String): String = text.encodeURLParameter()

    fun wallClockMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

    /** HTTP status and body; only its first [maxBytes] when it is longer. */
    suspend fun get(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Int = MAX_BODY_BYTES): Pair<Int, String> =
        httpRequestRaw("GET", url, headers = headers, body = "", maxResponseBodyBytes = maxBytes).let { it.status to it.body }

    suspend fun post(url: String, contentType: String, body: String, headers: Map<String, String> = emptyMap()): Pair<Int, String> =
        httpRequestRaw("POST", url, headers = headers + ("Content-Type" to contentType), body = body).let { it.status to it.body }
}
