package com.nuvio.tv.shonti

import android.content.Context
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * ShontiNuvio: "תרגום כל הקטלוגים לעברית" (owner pick 2026-12-12, idea from Cha1m's app). Rows from add-ons other than
 * our own (Cinemeta, streaming catalogs, MDBList / Trakt lists, anime...) show the Hebrew title and overview from TMDB
 * when TMDB has them. Our own add-ons (shonti-nuvio.dev) are already Hebrew and are left alone, and nothing changes
 * when the user picked English titles on the Shonti page or turned this off.
 *
 * Only the name and the description change; posters stay as the add-on sent them (rating badges, RPDB...).
 * Results (also "TMDB has no Hebrew") are kept on the device for 14 days, so a row is translated once. A row waits at
 * most ~2.5 s for missing titles; the rest keep loading in the background and show on the next visit.
 */
object ShontiCatalogTranslator {
    private const val TAG = "ShontiCatalogHe"
    private const val PREFS = "shonti_catalog_he"
    private const val KEY_ENABLED = "enabled"
    private const val TTL_MS = 14L * 24 * 3600_000
    private const val WAIT_MS = 2_500L
    private const val MAX_ENTRIES = 20_000

    private data class Entry(val name: String?, val overview: String?, val at: Long)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val inFlight = ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Entry?>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val permits = Semaphore(8)
    @Volatile private var loaded = false
    @Volatile private var dirty = false
    @Volatile private var saveScheduled = false
    private lateinit var appContext: Context

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    private fun active(context: Context): Boolean {
        if (BuildConfig.TMDB_API_KEY.isBlank() || !isEnabled(context)) return false
        // The Shonti page's "titles in English" switch wins.
        val prefs = context.getSharedPreferences("shonti_build", Context.MODE_PRIVATE) // ShontiBuildService.PREFS
        val lang = prefs.getString("meta_language", null)?.takeIf { it == "he" || it == "en" } // KEY_META_LANG
            ?: if (com.nuvio.tv.LocaleCache.localeTag.startsWith("en", ignoreCase = true)) "en" else "he"
        return lang != "en"
    }

    suspend fun translate(context: Context, items: List<MetaPreview>, addonBaseUrl: String): List<MetaPreview> {
        if (items.isEmpty()) return items
        if (addonBaseUrl.contains("shonti-nuvio.dev", ignoreCase = true)) return items
        if (!active(context)) return items
        appContext = context.applicationContext
        ensureLoaded()
        val now = System.currentTimeMillis()
        val wanted = items.mapNotNull { item -> keyFor(item)?.let { item to it } }
            .filterNot { (item, _) -> isHebrew(item.name) && isHebrew(item.description) }
        if (wanted.isEmpty()) return items
        val missing = wanted.map { it.second }.distinct().filter { key -> cache[key]?.let { now - it.at > TTL_MS } ?: true }
        if (missing.isNotEmpty()) {
            val jobs = missing.map { key -> fetchAsync(key) }
            withTimeoutOrNull(WAIT_MS) { jobs.awaitAll() }
        }
        val byKey = wanted.associate { (item, key) -> item.id to key }
        return items.map { item ->
            val entry = byKey[item.id]?.let { cache[it] } ?: return@map item
            item.copy(
                name = entry.name?.takeIf { isHebrew(it) && !isHebrew(item.name) } ?: item.name,
                description = entry.overview?.takeIf { isHebrew(it) && !isHebrew(item.description) } ?: item.description
            )
        }
    }

    private fun keyFor(item: MetaPreview): String? {
        val kind = when (item.rawType.lowercase()) {
            "movie" -> "movie"
            "series", "tv", "show" -> "tv"
            else -> return null
        }
        val imdb = Regex("tt\\d{5,}").find(item.id)?.value ?: item.imdbId?.takeIf { it.startsWith("tt") }
        if (imdb != null) return "$kind:imdb:$imdb"
        val tmdb = Regex("^tmdb:(\\d+)").find(item.id)?.groupValues?.get(1) ?: return null
        return "$kind:tmdb:$tmdb"
    }

    private fun fetchAsync(key: String): kotlinx.coroutines.Deferred<Entry?> =
        inFlight.getOrPut(key) {
            scope.async {
                try {
                    permits.withPermit { fetch(key) }?.also { entry ->
                        cache[key] = entry
                        markDirty()
                    }
                } finally {
                    inFlight.remove(key)
                }
            }
        }

    private fun fetch(key: String): Entry? {
        val apiKey = BuildConfig.TMDB_API_KEY.trim()
        val (kind, source, id) = key.split(":").let { Triple(it[0], it[1], it[2]) }
        val now = System.currentTimeMillis()
        val obj = try {
            if (source == "imdb") {
                val found = json("https://api.themoviedb.org/3/find/$id?api_key=$apiKey&external_source=imdb_id&language=he-IL")
                    ?: return null
                val list = found.optJSONArray(if (kind == "movie") "movie_results" else "tv_results")
                    ?.takeIf { it.length() > 0 }
                    ?: found.optJSONArray(if (kind == "movie") "tv_results" else "movie_results")
                list?.optJSONObject(0) ?: return Entry(null, null, now) // TMDB does not know it
            } else {
                json("https://api.themoviedb.org/3/$kind/$id?api_key=$apiKey&language=he-IL") ?: return null
            }
        } catch (e: Exception) {
            Log.w(TAG, "TMDB lookup failed for $key: ${e.javaClass.simpleName}")
            return null
        }
        val name = (obj.optString("title").ifBlank { obj.optString("name") }).trim().takeIf { it.isNotBlank() }
        val overview = obj.optString("overview").trim().takeIf { it.isNotBlank() }
        return Entry(name?.takeIf(::isHebrew), overview?.takeIf(::isHebrew), now)
    }

    private fun json(url: String): JSONObject? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 10_000
        }
        return try {
            when (conn.responseCode) {
                200 -> conn.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                404 -> JSONObject()
                else -> null
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun isHebrew(text: String?): Boolean = text != null && text.any { it.code in 0x05D0..0x05EA }

    private fun cacheFile(): File = File(appContext.cacheDir, "shonti_catalog_he.json")

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            val file = cacheFile()
            if (!file.exists()) return@runCatching
            val root = JSONObject(file.readText())
            val now = System.currentTimeMillis()
            root.keys().forEach { key ->
                val o = root.optJSONObject(key) ?: return@forEach
                val at = o.optLong("t")
                if (now - at > TTL_MS) return@forEach
                cache[key] = Entry(o.optString("n").ifBlank { null }, o.optString("o").ifBlank { null }, at)
            }
        }.onFailure { Log.w(TAG, "cache read failed: ${it.javaClass.simpleName}") }
    }

    private fun markDirty() {
        dirty = true
        if (saveScheduled) return
        saveScheduled = true
        scope.launch {
            kotlinx.coroutines.delay(5_000)
            saveScheduled = false
            if (dirty) save()
        }
    }

    @Synchronized
    private fun save() {
        dirty = false
        runCatching {
            val entries = cache.entries.sortedByDescending { it.value.at }.take(MAX_ENTRIES)
            val root = JSONObject()
            entries.forEach { (key, e) ->
                root.put(key, JSONObject().put("n", e.name ?: "").put("o", e.overview ?: "").put("t", e.at))
            }
            val tmp = File(appContext.cacheDir, "shonti_catalog_he.json.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(cacheFile())
        }.onFailure { Log.w(TAG, "cache write failed: ${it.javaClass.simpleName}") }
    }
}
