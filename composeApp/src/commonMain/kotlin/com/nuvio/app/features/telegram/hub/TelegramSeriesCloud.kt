package com.nuvio.app.features.telegram.hub

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.shonti.ShontiStorage
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.time.Clock

/**
 * ShontiNuvio: the viewer's Telegram series follow their Nuvio account, so a series added on the TV app shows up
 * here (and on the Home screen) and the other way round (Liran's idea, owner OK 2026-12-20). Same as the TV app's
 * TelegramSeriesCloud.
 *
 * Only the series definition goes to shonti-nuvio.dev /api/public/app/telegram-series (channel id, name, keywords,
 * artwork), under the app's own Nuvio session. Episodes are read from the channel in this phone's Telegram, so a
 * series whose channel this Telegram account isn't in is skipped. A removed series stays on the server as "deleted"
 * so the other devices drop it too. Disconnecting Telegram clears only this phone.
 */
object TelegramSeriesCloud {
    private val log = Logger.withTag("TelegramSeriesCloud")
    private const val API = "https://shonti-nuvio.dev/api/public/app/telegram-series"
    private const val KEY_PENDING_DELETES = "tghub_series_pending_deletes"
    private const val MIN_INTERVAL_MS = 3 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private var started = false
    private var lastSyncAt = 0L

    @Serializable
    private data class Item(val key: String = "", val deleted: Boolean = false, val updatedAtMs: Long = 0, val series: Remote? = null)

    @Serializable
    private data class Remote(
        val chatId: Long = 0,
        val name: String = "",
        val chatTitle: String? = null,
        val keywords: List<String> = emptyList(),
        val tmdbId: Int? = null,
        val poster: String? = null,
        val background: String? = null,
        val overview: String? = null,
        val year: Int? = null,
        val createdAtMs: Long? = null,
    )

    @Serializable
    private data class ListResponse(val ok: Boolean = false, val items: List<Item> = emptyList())

    /** "<chatId>|<keywords sorted, lowercase>", the same rule as the site and the TV app. */
    fun keyOf(chatId: Long, keywords: List<String>): String =
        "$chatId|" + keywords.map { it.trim().lowercase().take(60) }.filter { it.isNotEmpty() }.distinct().take(20).sorted().joinToString(",")

    fun keyOf(series: TelegramHub.HubSeries): String = keyOf(series.chatId, series.keywords)

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    /** Once per app run: syncs whenever Telegram signs in. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            TelegramHub.signedIn.distinctUntilChanged().collect { signedIn -> if (signedIn) sync(force = true) }
        }
    }

    /** The Home screen or the Telegram screen came up: pick up series added on other devices (3 minutes apart). */
    fun requestSync() {
        if (now() - lastSyncAt < MIN_INTERVAL_MS) return
        scope.launch { sync(force = false) }
    }

    fun pushUpsert(series: TelegramHub.HubSeries) {
        scope.launch {
            val token = token() ?: return@launch
            setPendingDeletes(pendingDeletes() - keyOf(series))
            post(token, upsertBody(series))
        }
    }

    fun pushDelete(series: TelegramHub.HubSeries) {
        val key = keyOf(series)
        setPendingDeletes(pendingDeletes() + key)
        scope.launch {
            val token = token() ?: return@launch
            if (post(token, deleteBody(key))) setPendingDeletes(pendingDeletes() - key)
        }
    }

    suspend fun sync(force: Boolean): Unit = mutex.withLock {
        if (!force && now() - lastSyncAt < MIN_INTERVAL_MS) return@withLock
        if (!TelegramHub.isSignedIn()) return@withLock
        val token = token() ?: return@withLock
        lastSyncAt = now()
        runCatching {
            pendingDeletes().forEach { key -> if (post(token, deleteBody(key))) setPendingDeletes(pendingDeletes() - key) }
            val response = httpRequestRaw(
                method = "GET",
                url = API,
                headers = mapOf("Authorization" to "Bearer $token", "Accept" to "application/json"),
                body = "",
            )
            if (response.status != 200) return@runCatching
            val items = json.decodeFromString(ListResponse.serializer(), response.body).items
            val local = TelegramHub.series().associateBy { keyOf(it) }
            val seen = HashSet<String>()
            for (item in items) {
                if (item.key.isBlank()) continue
                seen += item.key
                val mine = local[item.key]
                if (item.deleted) {
                    if (mine == null) continue
                    // added here again after another device removed it: this phone's add wins
                    if (mine.createdAtMs > item.updatedAtMs) post(token, upsertBody(mine))
                    else TelegramHub.removeSeries(mine, fromCloud = true)
                    continue
                }
                if (mine != null) continue
                val remote = item.series ?: continue
                if (remote.chatId == 0L || remote.name.isBlank()) continue
                if (!TelegramHub.canOpenChat(remote.chatId)) continue // not in this Telegram account
                TelegramHub.addSeries(
                    TelegramHub.HubSeries(
                        chatId = remote.chatId,
                        name = remote.name,
                        keywords = remote.keywords,
                        chatTitle = remote.chatTitle,
                        tmdbId = remote.tmdbId,
                        poster = remote.poster,
                        background = remote.background,
                        overview = remote.overview,
                        year = remote.year,
                        createdAtMs = remote.createdAtMs ?: now(),
                    ),
                    fromCloud = true,
                )
            }
            local.filterKeys { it !in seen }.values.forEach { post(token, upsertBody(it)) }
        }.onFailure { log.w { "Telegram series sync failed: ${it.message}" } }
    }

    private fun upsertBody(s: TelegramHub.HubSeries): JsonObject = buildJsonObject {
        put("op", "upsert")
        put("series", buildJsonObject {
            put("chatId", s.chatId)
            put("name", s.name)
            s.chatTitle?.let { put("chatTitle", it) }
            putJsonArray("keywords") { s.keywords.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
            s.tmdbId?.let { put("tmdbId", it) }
            s.poster?.takeIf { it.startsWith("https://") }?.let { put("poster", it) }
            s.background?.takeIf { it.startsWith("https://") }?.let { put("background", it) }
            s.overview?.let { put("overview", it) }
            s.year?.let { put("year", it) }
            if (s.createdAtMs > 0) put("createdAtMs", s.createdAtMs)
        })
    }

    private fun deleteBody(key: String): JsonObject = buildJsonObject {
        put("op", "delete")
        put("key", key)
    }

    private suspend fun post(token: String, body: JsonObject): Boolean = runCatching {
        httpRequestRaw(
            method = "POST",
            url = API,
            headers = mapOf("Authorization" to "Bearer $token", "Content-Type" to "application/json"),
            body = body.toString(),
        ).status in 200..299
    }.getOrDefault(false)

    private fun token(): String? =
        runCatching { SupabaseProvider.client.auth.currentAccessTokenOrNull() }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun pendingDeletes(): Set<String> = runCatching {
        json.decodeFromString(ListSerializer(String.serializer()), ShontiStorage.getString(KEY_PENDING_DELETES).orEmpty().ifBlank { "[]" }).toSet()
    }.getOrDefault(emptySet())

    private fun setPendingDeletes(keys: Set<String>) {
        ShontiStorage.putString(KEY_PENDING_DELETES, if (keys.isEmpty()) null else json.encodeToString(ListSerializer(String.serializer()), keys.toList()))
    }
}
