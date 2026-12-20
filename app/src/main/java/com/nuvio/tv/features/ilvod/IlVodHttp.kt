package com.nuvio.tv.features.ilvod

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Plain HTTP for the broadcaster sites, with a browser user agent (the sites refuse app agents). */
class IlVodHttp(base: OkHttpClient = OkHttpClient()) {
    private val client: OkHttpClient = base.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun get(url: String, headers: Map<String, String> = emptyMap()): String? = try {
        val request = Request.Builder().url(url).apply {
            header("User-Agent", BROWSER_UA)
            header("Accept-Language", "he-IL,he;q=0.9,en;q=0.8")
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    } catch (e: Exception) {
        IlVodLog.w("GET failed ${url.take(120)}", e)
        null
    }

    fun postJson(url: String, body: String, headers: Map<String, String> = emptyMap()): String? = try {
        val request = Request.Builder().url(url)
            // Bytes, so OkHttp adds no "; charset": Kaltura answers empty XML to that.
            .post(body.toByteArray().toRequestBody(JSON))
            .apply {
                header("User-Agent", BROWSER_UA)
                header("Accept", "application/json, text/plain, */*")
                headers.forEach { (k, v) -> header(k, v) }
            }.build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    } catch (e: Exception) {
        IlVodLog.w("POST failed ${url.take(120)}", e)
        null
    }

    fun json(url: String, headers: Map<String, String> = emptyMap()): JSONObject? =
        get(url, headers)?.let { text -> runCatching { JSONObject(text) }.getOrNull() }

    companion object {
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        private val JSON = "application/json".toMediaType()
    }
}

/** Logging without android.util so the clients also run in a plain JVM check. */
object IlVodLog {
    @Volatile
    var sink: (String, Throwable?) -> Unit = { _, _ -> }

    fun w(message: String, error: Throwable? = null) = sink(message, error)
}

internal fun JSONObject.str(name: String): String? =
    optString(name, "").trim().takeIf { it.isNotEmpty() && it != "null" }

internal fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optJSONObject(it) }
}
