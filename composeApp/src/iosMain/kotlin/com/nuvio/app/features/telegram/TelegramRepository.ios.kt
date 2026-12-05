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

data class TelegramVideoMessage(
    val messageId: Long,
    val chatId: Long,
    val fileName: String,
    val fileId: Int,
    val fileSize: Long,
    val duration: Int,
    val mimeType: String,
    val caption: String,
    /** The file's lasting remote id (file ids change between launches). */
    val remoteId: String = "",
)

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
                val msg = element as? JsonObject ?: continue
                val content = msg.obj("content") ?: continue
                val caption = content.obj("caption")?.str("text").orEmpty()
                val item = when (content.type) {
                    "messageDocument" -> {
                        val doc = content.obj("document") ?: continue
                        val mime = doc.str("mime_type").orEmpty()
                        if (!mime.startsWith("video/") && mime != "application/x-matroska") continue
                        val file = doc.obj("document") ?: continue
                        video(msg, doc.str("file_name").orEmpty(), file, 0, mime, caption)
                    }
                    "messageVideo" -> {
                        val v = content.obj("video") ?: continue
                        val file = v.obj("video") ?: continue
                        video(msg, v.str("file_name").orEmpty(), file, v.str("duration")?.toIntOrNull() ?: 0,
                            v.str("mime_type").orEmpty(), caption)
                    }
                    else -> null
                } ?: continue
                if (seen.add(item.fileName to item.fileSize)) results.add(item)
            }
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
