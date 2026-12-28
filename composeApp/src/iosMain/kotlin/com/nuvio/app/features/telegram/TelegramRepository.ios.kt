package com.nuvio.app.features.telegram

import co.touchlab.kermit.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNumber

/** iOS twin of the Android TelegramRepository: session kept under Library/Application Support. */
@OptIn(ExperimentalForeignApi::class)
object TelegramRepository {
    private val log = Logger.withTag("TelegramRepository")
    private val fm get() = NSFileManager.defaultManager
    private val baseDir: String by lazy {
        val dir = NSHomeDirectory() + "/Library/Application Support/telegram"
        fm.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
        dir
    }
    private val markerPath get() = "$baseDir/tdlib_session_ok"

    val authState: StateFlow<TelegramAuthState> get() = TelegramClient.authState
    val signInError: StateFlow<String?> get() = TelegramClient.signInError

    internal fun initialize() {
        if (!TelegramConfig.isConfigured || !TelegramClient.isAvailable) return
        TelegramStreamingProxy.start()
        runCatching { com.nuvio.app.features.telegram.live.TelegramLive.start() }
        if (fm.fileExistsAtPath(markerPath)) {
            TelegramClient.initialize(baseDir)
        } else {
            remove("$baseDir/tdlib")
            remove("$baseDir/tdlib_files")
        }
    }

    internal fun markSessionOk() {
        fm.createFileAtPath(markerPath, contents = null, attributes = null)
    }

    fun isAuthenticated(): Boolean = TelegramClient.authState.value is TelegramAuthState.Ready

    /** A saved session exists (it signs in by itself at app start). */
    fun hasSession(): Boolean = fm.fileExistsAtPath(markerPath)

    fun startAuth() {
        if (!TelegramConfig.isConfigured) return
        TelegramClient.initialize(baseDir)
    }

    /** Another try after a failed or stuck sign-in. */
    fun retryAuth() {
        if (!TelegramConfig.isConfigured) return
        if (TelegramClient.authState.value is TelegramAuthState.Idle) startAuth() else TelegramClient.retry()
    }

    fun requestQrCode() = TelegramClient.requestQrCode()
    fun submitPhone(phone: String) = TelegramClient.submitPhone(phone)
    fun submitCode(code: String) = TelegramClient.submitCode(code)
    fun submitPassword(password: String) = TelegramClient.submitPassword(password)

    fun disconnect() {
        runCatching { com.nuvio.app.features.telegram.live.TelegramLive.clear() }
        TelegramClient.reset()
        remove(markerPath)
        remove("$baseDir/tdlib")
        remove("$baseDir/tdlib_files")
        log.d { "Wiped TDLib session and files" }
    }

    fun getCacheSize(): Long {
        val dir = "$baseDir/tdlib_files"
        val paths = fm.subpathsAtPath(dir) ?: return 0L
        return paths.sumOf { sub ->
            val attrs = fm.attributesOfItemAtPath("$dir/$sub", error = null)
            ((attrs?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L)
        }
    }

    fun clearCache() {
        val dir = "$baseDir/tdlib_files"
        fm.contentsOfDirectoryAtPath(dir, error = null)?.forEach { remove("$dir/$it") }
    }

    private fun remove(path: String) {
        if (fm.fileExistsAtPath(path)) fm.removeItemAtPath(path, error = null)
    }

    suspend fun searchVideoMessages(query: String, limit: Int = 50): List<TelegramVideoMessage> {
        if (!isAuthenticated()) return emptyList()
        val seen = mutableSetOf<Pair<String, Long>>()
        val results = mutableListOf<TelegramVideoMessage>()
        for (filter in listOf("searchMessagesFilterDocument", "searchMessagesFilterVideo")) {
            val found = TelegramClient.sendRequest(buildJsonObject {
                put("@type", "searchMessages")
                put("query", query)
                put("offset", "")
                put("limit", limit)
                put("filter", buildJsonObject { put("@type", filter) })
                put("min_date", 0)
                put("max_date", 0)
            }) ?: continue
            val messages = found["messages"] as? kotlinx.serialization.json.JsonArray ?: continue
            for (element in messages) {
                val item = parseVideo(element as? JsonObject ?: continue) ?: continue
                if (seen.add(item.fileName to item.fileSize)) results.add(item)
            }
        }
        return results
    }

    private val publicPostCache = HashMap<String, List<TelegramVideoMessage>>()

    /**
     * ShontiNuvio: video posts from ALL public Telegram channels (Telegram's "search public posts"),
     * only when the query is one of Telegram's free daily searches; never pays Stars.
     */
    suspend fun searchPublicVideoPosts(query: String, limit: Int = 50): List<TelegramVideoMessage> {
        if (!isAuthenticated()) return emptyList()
        val key = query.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        publicPostCache[key]?.let { return it }
        val limits = TelegramClient.sendRequest(buildJsonObject {
            put("@type", "getPublicPostSearchLimits")
            put("query", query)
        }) ?: return emptyList()
        // A query is free when Telegram cached it (is_current_query_free) or a free search is left today
        // (remaining_free_query_count > 0). star_count stays 0, so nothing is ever paid.
        if (limits.str("@type") != "publicPostSearchLimits") return emptyList()
        val freeLeft = (limits.str("remaining_free_query_count")?.toIntOrNull() ?: 0) > 0
        if (limits.str("is_current_query_free") != "true" && !freeLeft) return emptyList()
        val found = TelegramClient.sendRequest(buildJsonObject {
            put("@type", "searchPublicPosts")
            put("query", query)
            put("offset", "")
            put("limit", limit)
            put("star_count", 0)
        }) ?: return emptyList()
        val messages = found["messages"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        val seen = mutableSetOf<Pair<String, Long>>()
        val videos = messages.mapNotNull { element ->
            parseVideo(element as? JsonObject ?: return@mapNotNull null)?.takeIf { seen.add(it.fileName to it.fileSize) }
                ?.copy(isPublicPost = true)
        }
        publicPostCache[key] = videos
        return videos
    }

    private fun parseVideo(msg: JsonObject): TelegramVideoMessage? {
        val content = msg.obj("content") ?: return null
        val caption = content.obj("caption")?.str("text").orEmpty()
        return when (content.type) {
            "messageDocument" -> {
                val doc = content.obj("document") ?: return null
                val mime = doc.str("mime_type").orEmpty()
                if (!mime.startsWith("video/") && mime != "application/x-matroska") return null
                val file = doc.obj("document") ?: return null
                video(msg, doc.str("file_name").orEmpty(), file, 0, mime, caption)
            }
            "messageVideo" -> {
                val v = content.obj("video") ?: return null
                val file = v.obj("video") ?: return null
                video(msg, v.str("file_name").orEmpty(), file, v.str("duration")?.toIntOrNull() ?: 0,
                    v.str("mime_type").orEmpty(), caption)
            }
            else -> null
        }
    }

    /** Chats and channels the user is in (and public ones) whose name contains [query]: id to title. */
    suspend fun findChatsByTitle(query: String, limit: Int = 20): List<Pair<Long, String>> {
        if (!isAuthenticated()) return emptyList()
        val ids = LinkedHashSet<Long>()
        for (type in listOf("searchChats", "searchChatsOnServer")) {
            val chats = TelegramClient.sendRequest(buildJsonObject {
                put("@type", type)
                put("query", query)
                put("limit", limit)
            }) ?: continue
            (chats["chat_ids"] as? kotlinx.serialization.json.JsonArray)?.forEach { id -> id.asLong()?.let { ids.add(it) } }
        }
        return ids.mapNotNull { id ->
            val chat = TelegramClient.sendRequest(buildJsonObject {
                put("@type", "getChat")
                put("chat_id", id)
            }) ?: return@mapNotNull null
            if (chat.type != "chat") null else chat.str("title")?.let { id to it }
        }
    }

    /** Video posts inside one chat that match [query] (videos and video files). */
    suspend fun searchChatVideos(chatId: Long, query: String, limit: Int = 50): List<TelegramVideoMessage> {
        if (!isAuthenticated()) return emptyList()
        val results = mutableListOf<TelegramVideoMessage>()
        for (filter in listOf("searchMessagesFilterVideo", "searchMessagesFilterDocument")) {
            val found = TelegramClient.sendRequest(buildJsonObject {
                put("@type", "searchChatMessages")
                put("chat_id", chatId)
                put("query", query)
                put("from_message_id", 0)
                put("offset", 0)
                put("limit", limit)
                put("filter", buildJsonObject { put("@type", filter) })
            }) ?: continue
            val messages = found["messages"] as? kotlinx.serialization.json.JsonArray ?: continue
            messages.forEach { element -> (element as? JsonObject)?.let(::parseVideo)?.let(results::add) }
        }
        return results
    }

    private fun video(msg: JsonObject, name: String, file: JsonObject, duration: Int, mime: String, caption: String) =
        TelegramVideoMessage(
            messageId = msg["id"].asLong() ?: 0L,
            chatId = msg["chat_id"].asLong() ?: 0L,
            fileName = name,
            fileId = file.str("id")?.toIntOrNull() ?: 0,
            fileSize = file["size"].asLong() ?: 0L,
            duration = duration,
            mimeType = mime,
            caption = caption,
            remoteId = file.obj("remote")?.str("id").orEmpty(),
        )

    fun getStreamUrl(fileId: Int, remoteId: String = ""): String = TelegramStreamingProxy.getUrl(fileId, remoteId)
}
