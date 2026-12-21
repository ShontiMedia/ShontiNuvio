package com.nuvio.tv.shonti

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * ShontiNuvio: a photo from Wikipedia for cast and crew that TMDB has no picture of (idea from Eclipse TV).
 * Only the person's name is sent (never the title, profile or account). Hebrew names are looked up on the
 * Hebrew Wikipedia, other names on the English one. A page counts only if it is about an actor/director,
 * so a namesake does not get someone else's face. On by default; Shonti page switch.
 */
object ShontiCastPortrait {
    private const val PREFS = "shonti_details"
    private const val KEY = "wiki_cast_photos"
    private const val MISS = ""

    private val gate = Semaphore(2)
    private val cache = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 256
    }

    private val nameOk = Regex("[\\p{L}\\p{M} .’'·-]{2,90}")
    private val hebrew = Regex("[\\u0590-\\u05FF]")
    private val roleEn = Regex("\\b(actor|actress|comedian|director|filmmaker|screenwriter|writer|producer|presenter|singer)\\b", RegexOption.IGNORE_CASE)
    private val roleHe = Regex("(שחקן|שחקנית|במאי|במאית|תסריטאי|תסריטאית|מפיק|מפיקה|קומיקאי|קומיקאית|זמר|זמרת|מנחה|שדרן|שדרנית)")

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
    }

    /** A photo URL on Wikimedia for [name], or null. Results (also misses) are kept for this app session. */
    suspend fun find(context: Context, name: String): String? {
        if (!isEnabled(context)) return null
        val clean = name.trim()
        if (!nameOk.matches(clean)) return null
        synchronized(cache) { cache[clean] }?.let { return it.ifEmpty { null } }
        return withContext(Dispatchers.IO) {
            gate.withPermit {
                synchronized(cache) { cache[clean] }?.let { return@withPermit it.ifEmpty { null } }
                val he = hebrew.containsMatchIn(clean)
                val titles = if (he) listOf(clean, "$clean (שחקן)", "$clean (שחקנית)")
                else listOf(clean, "$clean (actor)", "$clean (actress)", "$clean (filmmaker)")
                var found: String? = null
                var failed = false
                for (title in titles) {
                    found = try {
                        lookup(if (he) "he" else "en", title, if (he) roleHe else roleEn)
                    } catch (_: java.io.IOException) {
                        failed = true; null
                    } catch (_: org.json.JSONException) {
                        null
                    }
                    if (found != null || failed) break
                }
                // A network failure is not remembered, so the next visit tries again.
                if (found != null || !failed) synchronized(cache) { cache[clean] = found ?: MISS }
                found
            }
        }
    }

    private fun lookup(lang: String, title: String, role: Regex): String? {
        val slug = URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("%28", "(").replace("%29", ")")
        val connection = URL("https://$lang.wikipedia.org/api/rest_v1/page/summary/$slug?redirect=true")
            .openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 7_000
            connection.setRequestProperty("User-Agent", com.nuvio.tv.core.image.ImageUserAgentInterceptor.USER_AGENT)
            val code = connection.responseCode
            // Busy or down: not a "no photo" answer, so it must not be remembered as one.
            if (code == 429 || code >= 500) throw java.io.IOException("wikipedia $code")
            if (code != 200) return null
            val page = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (page.optString("type") != "standard") return null
            val about = page.optString("description") + " " + page.optString("extract").take(240)
            if (!role.containsMatchIn(about)) return null
            page.optJSONObject("thumbnail")?.optString("source")?.takeIf {
                it.startsWith("https://upload.wikimedia.org/") || it.startsWith("https://thumb.wikimedia.org/")
            }
        } finally {
            connection.disconnect()
        }
    }
}
