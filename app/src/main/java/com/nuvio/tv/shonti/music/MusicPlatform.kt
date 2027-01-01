package com.nuvio.tv.shonti.music

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** This app's own network and settings, for the music code that is the same on the TV and the phone. */
internal object MusicPlatform {
    @Volatile var context: Context? = null
        private set

    fun initialize(context: Context) {
        this.context = context.applicationContext
    }

    private val http by lazy {
        // A long song takes the lyrics' translation up to 40 seconds.
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(50, TimeUnit.SECONDS).build()
    }

    private fun prefs() = context?.getSharedPreferences("shonti_music", Context.MODE_PRIVATE)

    fun readSetting(key: String): String? = prefs()?.getString(key, null)?.takeIf { it.isNotEmpty() }

    fun writeSetting(key: String, value: String) {
        prefs()?.edit()?.putString(key, value)?.apply()
    }

    private fun ResponseBody.start(maxBytes: Int): String {
        val from = source()
        from.request(maxBytes.toLong())
        return from.buffer.readString(minOf(from.buffer.size, maxBytes.toLong()), contentType()?.charset() ?: Charsets.UTF_8)
    }

    fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

    fun wallClockMs(): Long = System.currentTimeMillis()

    /** HTTP status and body; only its first [maxBytes] when it is longer. */
    suspend fun get(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Int? = null): Pair<Int, String> =
        send(url, null, null, headers, maxBytes)

    suspend fun post(url: String, contentType: String, body: String, headers: Map<String, String> = emptyMap()): Pair<Int, String> =
        send(url, contentType, body, headers)

    private suspend fun send(url: String, type: String?, body: String?, headers: Map<String, String>, maxBytes: Int? = null) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
            if (body != null) post(body.toRequestBody(type?.toMediaType()))
        }.build()
        http.newCall(request).execute().use { it.code to (if (maxBytes == null) it.body?.string() else it.body?.start(maxBytes)).orEmpty() }
    }
}
