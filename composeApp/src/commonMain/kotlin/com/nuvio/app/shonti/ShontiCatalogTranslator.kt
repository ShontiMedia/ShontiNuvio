package com.nuvio.app.shonti

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * ShontiNuvio: "תרגום כל הקטלוגים לעברית" (owner pick 2026-12-12, same as the TV app). Rows from add-ons other than our
 * own (Cinemeta, streaming catalogs, MDBList / Trakt lists, anime...) show the Hebrew title and overview from TMDB when
 * TMDB has them. Our own add-ons (shonti-nuvio.dev) are already Hebrew and are left alone, and nothing changes when the
 * user picked English titles on the Shonti page or turned this off. Posters stay as the add-on sent them.
 * Results are kept for 14 days (the latest 3,000 on the device); a row waits at most ~2.5 s for missing titles.
 */
internal object ShontiCatalogTranslator {
    private const val KEY_ENABLED = "catalog_he_enabled"
    private const val KEY_CACHE = "catalog_he_cache"
    private const val TTL_MS = 14L * 24 * 3600_000
    private const val WAIT_MS = 2_500L
    private const val MAX_SAVED = 3_000

    private data class Entry(val name: String?, val overview: String?, val at: Long)

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val cache = HashMap<String, Entry>()
    private val inFlight = HashMap<String, Deferred<Unit>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val permits = Semaphore(6)
    private var loaded = false
    private var saveScheduled = false

    var enabled: Boolean
        get() = ShontiStorage.getString(KEY_ENABLED) != "0"
        set(value) = ShontiStorage.putString(KEY_ENABLED, if (value) "1" else "0")

    private fun now(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

    suspend fun translate(items: List<MetaPreview>, manifestUrl: String): List<MetaPreview> {
        if (items.isEmpty() || !enabled) return items
        if (manifestUrl.contains("shonti-nuvio.dev", ignoreCase = true)) return items
        if (ShontiBuildService.metaLanguage == "en") return items
        if (TmdbSettingsRepository.effectiveApiKey().isBlank()) return items
        val wanted = items.mapNotNull { item -> keyFor(item)?.let { item to it } }
            .filterNot { (item, _) -> isHebrew(item.name) && isHebrew(item.description) }
        if (wanted.isEmpty()) return items
        val jobs = lock.withLock {
            ensureLoaded()
            val t = now()
            wanted.map { it.second }.distinct()
                .filter { key -> cache[key]?.let { t - it.at > TTL_MS } ?: true }
                .map { key -> inFlight.getOrPut(key) { scope.async { fetchAndStore(key) } } }
        }
        if (jobs.isNotEmpty()) withTimeoutOrNull(WAIT_MS) { jobs.awaitAll() }
        val snapshot = lock.withLock { wanted.associate { (item, key) -> item.id to cache[key] } }
        return items.map { item ->
            val entry = snapshot[item.id] ?: return@map item
            item.copy(
                name = entry.name?.takeIf { !isHebrew(item.name) } ?: item.name,
                description = entry.overview?.takeIf { !isHebrew(item.description) } ?: item.description,
            )
        }
    }

    private fun keyFor(item: MetaPreview): String? {
        val kind = when (item.type.lowercase()) {
            "movie" -> "movie"
            "series", "tv", "show" -> "tv"
            else -> return null
        }
        Regex("tt\\d{5,}").find(item.id)?.value?.let { return "$kind:imdb:$it" }
        val tmdb = Regex("^tmdb:(\\d+)").find(item.id)?.groupValues?.get(1) ?: return null
        return "$kind:tmdb:$tmdb"
    }

    private suspend fun fetchAndStore(key: String) {
        try {
            val entry = permits.withPermit { fetch(key) } ?: return
            lock.withLock {
                cache[key] = entry
                scheduleSave()
            }
        } finally {
            lock.withLock { inFlight.remove(key) }
        }
    }

    private suspend fun fetch(key: String): Entry? {
        val apiKey = TmdbSettingsRepository.effectiveApiKey().trim()
        val parts = key.split(":")
        val kind = parts[0]
        val id = parts[2]
        val obj: JsonObject = runCatching {
            if (parts[1] == "imdb") {
                val found = json.parseToJsonElement(
                    httpGetText("https://api.themoviedb.org/3/find/$id?api_key=$apiKey&external_source=imdb_id&language=he-IL"),
                ).jsonObject
                val primary = found[if (kind == "movie") "movie_results" else "tv_results"]?.jsonArray
                val list = if (primary.isNullOrEmpty()) found[if (kind == "movie") "tv_results" else "movie_results"]?.jsonArray else primary
                list?.firstOrNull()?.jsonObject ?: return Entry(null, null, now()) // TMDB does not know it
            } else {
                json.parseToJsonElement(httpGetText("https://api.themoviedb.org/3/$kind/$id?api_key=$apiKey&language=he-IL")).jsonObject
            }
        }.getOrNull() ?: return null
        fun str(k: String) = runCatching { obj[k]?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val name = str("title") ?: str("name")
        val overview = str("overview")
        return Entry(name?.takeIf(::isHebrew), overview?.takeIf(::isHebrew), now())
    }

    private fun isHebrew(text: String?): Boolean = text != null && text.any { it.code in 0x05D0..0x05EA }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val raw = ShontiStorage.getString(KEY_CACHE) ?: return
        runCatching {
            val t = now()
            json.parseToJsonElement(raw).jsonObject.forEach { (key, value) ->
                val o = value.jsonObject
                val at = o["t"]?.jsonPrimitive?.longOrNull ?: return@forEach
                if (t - at > TTL_MS) return@forEach
                cache[key] = Entry(
                    o["n"]?.jsonPrimitive?.contentOrNull?.ifBlank { null },
                    o["o"]?.jsonPrimitive?.contentOrNull?.ifBlank { null },
                    at,
                )
            }
        }
    }

    private fun scheduleSave() {
        if (saveScheduled) return
        saveScheduled = true
        scope.launch {
            delay(5_000)
            val text = lock.withLock {
                saveScheduled = false
                buildJsonObject {
                    cache.entries.sortedByDescending { it.value.at }.take(MAX_SAVED).forEach { (key, e) ->
                        put(key, buildJsonObject {
                            put("n", e.name ?: "")
                            put("o", e.overview?.take(600) ?: "")
                            put("t", e.at)
                        })
                    }
                }.toString()
            }
            ShontiStorage.putString(KEY_CACHE, text)
        }
    }
}
