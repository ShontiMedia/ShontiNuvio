package com.nuvio.app.features.telegram

import android.content.Context
import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.StateFlow
import org.drinkless.tdlib.TdApi
import java.io.File

object TelegramRepository {
    private val log = Logger.withTag("TelegramRepository")
    private var appContext: Context? = null

    val authState: StateFlow<TelegramAuthState> get() = TelegramClient.authState
    val signInError: StateFlow<String?> get() = TelegramClient.signInError

    fun initialize(context: Context) {
        appContext = context.applicationContext
        if (!TelegramConfig.isConfigured) return
        // ShontiNuvio (speed): the streaming proxy starts on the first Telegram video (getStreamUrl), not with the app.
        runCatching { com.nuvio.app.features.telegram.live.TelegramLive.start() }
        val hasSession = sessionMarker(context).exists()
        if (!hasSession) {
            File(context.filesDir, "tdlib").deleteRecursively()
            File(context.filesDir, "tdlib_files").deleteRecursively()
        } else {
            TelegramClient.initialize(context)
        }
    }

    private fun sessionMarker(context: Context) = File(context.filesDir, "tdlib_session_ok")

    fun isAuthenticated(): Boolean = TelegramClient.authState.value is TelegramAuthState.Ready

    /** A saved session exists (it signs in by itself at app start). */
    fun hasSession(): Boolean = appContext?.let { sessionMarker(it).exists() } ?: false

    fun startAuth() {
        if (!TelegramConfig.isConfigured) return
        appContext?.let { TelegramClient.initialize(it) }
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
        appContext?.let { wipeTdlibFiles(it) }
    }

    private fun wipeTdlibFiles(context: Context) {
        sessionMarker(context).delete()
        File(context.filesDir, "tdlib").deleteRecursively()
        File(context.filesDir, "tdlib_files").deleteRecursively()
        log.d { "Wiped TDLib session and files" }
    }

    fun getCacheSize(): Long {
        val ctx = appContext ?: return 0L
        val dir = File(ctx.filesDir, "tdlib_files")
        return if (dir.exists()) dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else 0L
    }

    fun clearCache() {
        val ctx = appContext ?: return
        File(ctx.filesDir, "tdlib_files").listFiles()?.forEach { it.deleteRecursively() }
    }

    suspend fun searchVideoMessages(
        query: String,
        limit: Int = 50
    ): List<TelegramVideoMessage> {
        if (!isAuthenticated()) return emptyList()

        val filters = listOf(
            TdApi.SearchMessagesFilterDocument(),
            TdApi.SearchMessagesFilterVideo()
        )
        val seen = mutableSetOf<Pair<String, Long>>()
        val results = mutableListOf<TelegramVideoMessage>()

        for (filter in filters) {
            val result = TelegramClient.sendRequest(TdApi.SearchMessages().also { req ->
                req.chatList = null
                req.query = query
                req.offset = ""
                req.limit = limit
                req.filter = filter
            })
            val found = (result as? TdApi.FoundMessages) ?: continue

            for (msg in found.messages) {
                when (val content = msg.content) {
                    is TdApi.MessageDocument -> {
                        val mime = content.document.mimeType
                        if (!mime.startsWith("video/") && mime != "application/x-matroska") continue
                        val key = content.document.fileName to content.document.document.size
                        if (seen.add(key)) {
                            results.add(
                                TelegramVideoMessage(
                                    messageId = msg.id,
                                    chatId = msg.chatId,
                                    fileName = content.document.fileName,
                                    fileId = content.document.document.id,
                                    fileSize = content.document.document.size,
                                    duration = 0,
                                    mimeType = mime,
                                    caption = content.caption.text,
                                    remoteId = content.document.document.remote?.id.orEmpty(),
                                )
                            )
                        }
                    }
                    is TdApi.MessageVideo -> {
                        val key = content.video.fileName to content.video.video.size
                        if (seen.add(key)) {
                            results.add(
                                TelegramVideoMessage(
                                    messageId = msg.id,
                                    chatId = msg.chatId,
                                    fileName = content.video.fileName,
                                    fileId = content.video.video.id,
                                    fileSize = content.video.video.size,
                                    duration = content.video.duration,
                                    mimeType = content.video.mimeType,
                                    caption = content.caption.text,
                                    remoteId = content.video.video.remote?.id.orEmpty(),
                                )
                            )
                        }
                    }
                    else -> continue
                }
            }
        }

        return results
    }

    private val publicPostCache = java.util.concurrent.ConcurrentHashMap<String, List<TelegramVideoMessage>>()

    /**
     * ShontiNuvio: video posts from ALL public Telegram channels, not only the chats the user joined
     * (Telegram's "search public posts"). Runs only when the query is one of Telegram's free daily
     * searches and never pays Stars; each query is sent once per run.
     */
    suspend fun searchPublicVideoPosts(query: String, limit: Int = 50): List<TelegramVideoMessage> {
        if (!isAuthenticated()) return emptyList()
        val key = query.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        publicPostCache[key]?.let { return it }
        val limits = runCatching { TelegramClient.sendRequest(TdApi.GetPublicPostSearchLimits(query)) }
            .getOrNull() as? TdApi.PublicPostSearchLimits ?: return emptyList()
        // Free when Telegram cached the query or a free search is left today; starCount 0 = never paid.
        if (!limits.isCurrentQueryFree && limits.remainingFreeQueryCount <= 0) return emptyList()
        val found = runCatching { TelegramClient.sendRequest(TdApi.SearchPublicPosts(query, "", limit, 0L)) }
            .getOrNull() as? TdApi.FoundPublicPosts ?: return emptyList()
        val videos = found.messages.mapNotNull { toVideoMessage(it) }.distinctBy { it.fileName to it.fileSize }
            .map { it.copy(isPublicPost = true) }
        publicPostCache[key] = videos
        return videos
    }

    private fun toVideoMessage(msg: TdApi.Message): TelegramVideoMessage? = when (val content = msg.content) {
        is TdApi.MessageDocument -> {
            val mime = content.document.mimeType
            if (!mime.startsWith("video/") && mime != "application/x-matroska") null
            else TelegramVideoMessage(
                messageId = msg.id,
                chatId = msg.chatId,
                fileName = content.document.fileName,
                fileId = content.document.document.id,
                fileSize = content.document.document.size,
                duration = 0,
                mimeType = mime,
                caption = content.caption.text,
                remoteId = content.document.document.remote?.id.orEmpty(),
            )
        }
        is TdApi.MessageVideo -> TelegramVideoMessage(
            messageId = msg.id,
            chatId = msg.chatId,
            fileName = content.video.fileName,
            fileId = content.video.video.id,
            fileSize = content.video.video.size,
            duration = content.video.duration,
            mimeType = content.video.mimeType,
            caption = content.caption.text,
            remoteId = content.video.video.remote?.id.orEmpty(),
        )
        else -> null
    }

    /** Chats and channels the user is in (and public ones) whose name contains [query]: id to title. */
    suspend fun findChatsByTitle(query: String, limit: Int = 20): List<Pair<Long, String>> {
        if (!isAuthenticated()) return emptyList()
        val ids = LinkedHashSet<Long>()
        for (request in listOf(TdApi.SearchChats(query, limit), TdApi.SearchChatsOnServer(query, limit))) {
            val chats = tryRequest(request) as? TdApi.Chats ?: continue
            chats.chatIds.forEach { ids.add(it) }
        }
        return ids.mapNotNull { id -> (tryRequest(TdApi.GetChat(id)) as? TdApi.Chat)?.let { id to it.title } }
    }

    /** Video posts inside one chat that match [query] (videos and video files). */
    suspend fun searchChatVideos(chatId: Long, query: String, limit: Int = 50): List<TelegramVideoMessage> {
        if (!isAuthenticated()) return emptyList()
        val results = mutableListOf<TelegramVideoMessage>()
        for (filter in listOf(TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterDocument())) {
            val found = tryRequest(TdApi.SearchChatMessages().also { req ->
                req.chatId = chatId
                req.query = query
                req.fromMessageId = 0
                req.offset = 0
                req.limit = limit
                req.filter = filter
            }) as? TdApi.FoundChatMessages ?: continue
            found.messages.mapNotNullTo(results) { toVideoMessage(it) }
        }
        return results
    }

    private suspend fun tryRequest(function: TdApi.Function<out TdApi.Object>): TdApi.Object? =
        try {
            TelegramClient.sendRequest(function)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    fun getStreamUrl(fileId: Int, remoteId: String = ""): String = TelegramStreamingProxy.getUrl(fileId, remoteId)
}
