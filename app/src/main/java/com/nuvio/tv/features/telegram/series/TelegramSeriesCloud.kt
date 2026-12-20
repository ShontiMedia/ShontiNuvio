package com.nuvio.tv.features.telegram.series

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.data.mediaserver.telegram.TelegramSeriesManager
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.auth.Auth
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * ShontiNuvio: the viewer's Telegram series follow their Nuvio account, so a series added on the TV shows up on
 * their phone app too and the other way round (Liran's idea, owner OK 2026-12-20).
 *
 * Only the series definition goes up (channel id, name, keywords, artwork) to shonti-nuvio.dev
 * /api/public/app/telegram-series, under the account of the app's own Nuvio session. Every device scans the channel
 * in its own Telegram, so a series whose channel this Telegram account can't open is skipped here.
 * A removed series stays on the server as "deleted", so the other devices drop it as well.
 * Disconnecting Telegram on one device clears only that device; nothing is sent.
 */
object TelegramSeriesCloud {
    private const val TAG = "TelegramSeriesCloud"
    private const val API = "https://shonti-nuvio.dev/api/public/app/telegram-series"
    private const val PREFS = "shonti_telegram_series_cloud"
    private const val KEY_PENDING_DELETES = "pending_deletes"
    private const val MIN_INTERVAL_MS = 3 * 60_000L

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface CloudEntryPoint {
        fun supabaseAuth(): Auth
        fun telegramSeriesManager(): TelegramSeriesManager
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var app: Context? = null
    @Volatile private var lastSyncAt = 0L

    /** The series' identity, the same rule as the site and the phone app: "<chatId>|<keywords sorted, lowercase>". */
    fun keyOf(chatId: Long, keywords: List<String>): String =
        "$chatId|" + keywords.map { it.trim().lowercase().take(60) }.filter { it.isNotEmpty() }.distinct().take(20).sorted().joinToString(",")

    fun keyOf(def: TelegramSeriesDef): String = keyOf(def.chatId, def.keywords)

    fun onAppStart(application: Application) {
        app = application.applicationContext
        scope.launch {
            TelegramRepository.authState.map { it is TelegramAuthState.Ready }.distinctUntilChanged().collect { ready ->
                if (ready) sync(force = true)
            }
        }
    }

    /** Coming back to the app: pick up series added on the viewer's other devices (at most every 3 minutes). */
    fun requestSync() {
        if (SystemClock.elapsedRealtime() - lastSyncAt < MIN_INTERVAL_MS) return
        scope.launch { sync(force = false) }
    }

    fun pushUpsert(def: TelegramSeriesDef) {
        val context = app ?: return
        scope.launch {
            val token = token(context) ?: return@launch
            removePendingDelete(context, keyOf(def))
            post(token, JSONObject().put("op", "upsert").put("series", toJson(def)))
        }
    }

    fun pushDelete(def: TelegramSeriesDef) {
        val context = app ?: return
        val key = keyOf(def)
        addPendingDelete(context, key)
        scope.launch {
            val token = token(context) ?: return@launch
            if (post(token, JSONObject().put("op", "delete").put("key", key))) removePendingDelete(context, key)
        }
    }

    suspend fun sync(force: Boolean): Unit = mutex.withLock {
        val context = app ?: return@withLock
        if (!force && SystemClock.elapsedRealtime() - lastSyncAt < MIN_INTERVAL_MS) return@withLock
        if (TelegramRepository.authState.value !is TelegramAuthState.Ready) return@withLock
        val token = token(context) ?: return@withLock
        lastSyncAt = SystemClock.elapsedRealtime()
        runCatching {
            pendingDeletes(context).forEach { key ->
                if (post(token, JSONObject().put("op", "delete").put("key", key))) removePendingDelete(context, key)
            }
            val items = get(token) ?: return@runCatching
            val manager = entryPoint(context).telegramSeriesManager()
            val local = TelegramSeriesStore.series().associateBy { keyOf(it) }
            val seen = HashSet<String>()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val key = item.optString("key")
                if (key.isBlank()) continue
                seen += key
                val mine = local[key]
                if (item.optBoolean("deleted")) {
                    if (mine == null) continue
                    // added here again after the other device removed it: this device's add wins
                    if (mine.createdAtMs > item.optLong("updatedAtMs")) post(token, JSONObject().put("op", "upsert").put("series", toJson(mine)))
                    else withContext(Dispatchers.Main) { manager.remove(mine.id, fromCloud = true) }
                    continue
                }
                if (mine != null) continue
                val remote = fromJson(item.optJSONObject("series") ?: continue) ?: continue
                if (TelegramRepository.chatTitle(remote.chatId).isBlank()) continue // not in this Telegram account
                withContext(Dispatchers.Main) { manager.addFromCloud(remote) }
            }
            local.filterKeys { it !in seen }.values.forEach { def ->
                post(token, JSONObject().put("op", "upsert").put("series", toJson(def)))
            }
        }.onFailure { Log.w(TAG, "Telegram series sync failed", it) }
    }

    // ---- Google sync (ReshapedSync, "sync settings" switch): the same series as one section of the Drive file ----

    const val GOOGLE_SECTION = "telegram/series"

    /** This TV's series for the Google file, by key; null while Telegram is not ready (so nothing looks deleted). */
    fun googleSection(): Map<String, kotlinx.serialization.json.JsonElement>? {
        if (TelegramRepository.authState.value !is TelegramAuthState.Ready) return null
        return TelegramSeriesStore.series().associate { def ->
            keyOf(def) to kotlinx.serialization.json.Json.parseToJsonElement(toJson(def).toString())
        }
    }

    /**
     * What the Google file has after the merge: series from the viewer's other devices are added (when this Telegram
     * account can open the channel), and ones this TV had synced before that the file dropped are removed.
     */
    suspend fun applyGoogle(values: Map<String, kotlinx.serialization.json.JsonElement>, synced: Set<String>) {
        val context = app ?: return
        if (TelegramRepository.authState.value !is TelegramAuthState.Ready) return
        val manager = entryPoint(context).telegramSeriesManager()
        val local = TelegramSeriesStore.series().associateBy { keyOf(it) }
        values.forEach { (key, value) ->
            if (key in local) return@forEach
            val remote = runCatching { fromJson(JSONObject(value.toString())) }.getOrNull() ?: return@forEach
            if (TelegramRepository.chatTitle(remote.chatId).isBlank()) return@forEach
            withContext(Dispatchers.Main) { manager.addFromCloud(remote) }
        }
        local.filterKeys { it !in values && it in synced }.values.forEach { def ->
            withContext(Dispatchers.Main) { manager.remove(def.id) }
        }
    }

    // ---- wire format ----

    private fun toJson(def: TelegramSeriesDef): JSONObject = JSONObject().apply {
        put("chatId", def.chatId)
        put("name", def.name)
        put("chatTitle", def.chatTitle)
        put("keywords", JSONArray(def.keywords))
        def.tmdbId?.let { put("tmdbId", it) }
        def.poster?.takeIf { it.startsWith("https://") }?.let { put("poster", it) }
        def.background?.takeIf { it.startsWith("https://") }?.let { put("background", it) }
        def.overview?.let { put("overview", it) }
        def.year?.let { put("year", it) }
        put("createdAtMs", def.createdAtMs)
    }

    private fun fromJson(o: JSONObject): TelegramSeriesDef? {
        val chatId = o.optLong("chatId").takeIf { it != 0L } ?: return null
        val name = o.optString("name").trim().ifBlank { return null }
        val keywords = o.optJSONArray("keywords")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty()
        return TelegramSeriesDef(
            id = "",
            chatId = chatId,
            chatTitle = o.optString("chatTitle").ifBlank { name },
            name = name,
            keywords = keywords,
            tmdbId = o.optInt("tmdbId").takeIf { it > 0 },
            poster = o.optString("poster").takeIf { it.startsWith("https://") },
            background = o.optString("background").takeIf { it.startsWith("https://") },
            overview = o.optString("overview").takeIf { it.isNotBlank() },
            year = o.optInt("year").takeIf { it > 0 },
            createdAtMs = o.optLong("createdAtMs").takeIf { it > 0 } ?: System.currentTimeMillis()
        )
    }

    // ---- network ----

    private fun entryPoint(context: Context) = EntryPointAccessors.fromApplication(context, CloudEntryPoint::class.java)

    private fun token(context: Context): String? =
        runCatching { entryPoint(context).supabaseAuth().currentAccessTokenOrNull() }.getOrNull()?.takeIf { it.isNotBlank() }

    private suspend fun get(token: String): JSONArray? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = open(token)
            try {
                if (conn.responseCode != 200) return@runCatching null
                JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("items")
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private suspend fun post(token: String, body: JSONObject): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val conn = open(token).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }

    private fun open(token: String): HttpURLConnection = (URL(API).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("Accept", "application/json")
    }

    // ---- removals made while offline ----

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun pendingDeletes(context: Context): Set<String> = prefs(context).getStringSet(KEY_PENDING_DELETES, emptySet()).orEmpty().toSet()
    private fun addPendingDelete(context: Context, key: String) =
        prefs(context).edit().putStringSet(KEY_PENDING_DELETES, pendingDeletes(context) + key).apply()
    private fun removePendingDelete(context: Context, key: String) {
        val current = pendingDeletes(context)
        if (key in current) prefs(context).edit().putStringSet(KEY_PENDING_DELETES, current - key).apply()
    }
}
