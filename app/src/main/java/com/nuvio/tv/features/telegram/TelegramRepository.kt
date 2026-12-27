package com.nuvio.tv.features.telegram

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.StateFlow
import org.drinkless.tdlib.TdApi
import java.io.File

data class TelegramVideoMessage(
    val messageId: Long,
    val chatId: Long,
    val fileName: String,
    val fileId: Int,
    val fileSize: Long,
    val duration: Int,
    val mimeType: String,
    val caption: String,
    /** Unix seconds the post was sent (0 = unknown). */
    val date: Int = 0,
    /** Found by the search across all public Telegram channels, not in the viewer's own chats. */
    val isPublicPost: Boolean = false,
)

object TelegramRepository {
    private const val TAG = "Telegram"
    private var appContext: Context? = null

    val authState: StateFlow<TelegramAuthState> get() = TelegramClient.authState
    val signInError: StateFlow<String?> get() = TelegramClient.signInError

    fun initialize(context: Context) {
        appContext = context.applicationContext
        if (!TelegramConfig.isConfigured) return
        com.nuvio.tv.features.telegram.series.TelegramSeriesStore.initialize(context.applicationContext)
        // ShontiNuvio (speed): the streaming proxy starts on the first Telegram video (getStreamUrl), not with the app.
        runCatching { com.nuvio.tv.features.telegram.live.TelegramLive.initialize(context.applicationContext) }
        // ShontiNuvio: videos streamed from Telegram used to stay in app data (files/tdlib_files) until the next
        // Telegram video, so one or two movies left gigabytes there. They now live in the cache folder, and the
        // old folder goes. Before TDLib starts, last session's streamed videos are dropped too.
        // Off the main thread: deleting gigabytes at start held the first screen on weak boxes.
        val app = context.applicationContext
        Thread({
            runCatching {
                File(app.filesDir, LEGACY_FILES_DIR).deleteRecursively()
                clearStreamedMedia(app)
                if (!sessionMarker(app).exists()) {
                    File(app.filesDir, "tdlib").deleteRecursively()
                    tdlibFilesDir(app).deleteRecursively()
                } else {
                    TelegramClient.initialize(app)
                }
            }.onFailure { Log.w(TAG, "Telegram start failed", it) }
        }, "TelegramStart").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }.start()
    }

    private const val LEGACY_FILES_DIR = "tdlib_files"

    /** Subfolders TDLib downloads whole videos into. Photos and thumbnails (small) stay. */
    private val STREAMED_MEDIA_DIRS = listOf("videos", "documents", "temp", "video_notes", "animations", "music", "voice")

    /** TDLib's files folder: in the cache folder, so the system's "Clear cache" can empty it without signing out. */
    fun tdlibFilesDir(context: Context): File = File(context.applicationContext.cacheDir, "tdlib_files")

    /** Makes sure TDLib's folders exist again after the system cleared the cache while the app ran. */
    fun ensureFilesDirs(context: Context) {
        val root = tdlibFilesDir(context)
        (STREAMED_MEDIA_DIRS + listOf("thumbnails", "photos", "profile_photos")).forEach { File(root, it).mkdirs() }
    }

    internal fun ensureFilesDirsIfKnown() {
        appContext?.let { runCatching { ensureFilesDirs(it) } }
    }

    /** Deletes the streamed video files, keeping the folders, so a running TDLib can keep writing. */
    private fun clearStreamedMedia(context: Context): Long {
        var freed = 0L
        val root = tdlibFilesDir(context)
        STREAMED_MEDIA_DIRS.forEach { name ->
            File(root, name).walkBottomUp().filter { it.isFile }.forEach { file ->
                val size = file.length()
                if (file.delete()) freed += size
            }
        }
        return freed
    }

    private fun sessionMarker(context: Context) = File(context.filesDir, "tdlib_session_ok")

    fun isAuthenticated(): Boolean = TelegramClient.authState.value is TelegramAuthState.Ready

    /** Signed in on this device before (Telegram may still be starting up). */
    fun hasSession(): Boolean = appContext?.let { sessionMarker(it).exists() } == true

    fun startAuth() {
        if (!TelegramConfig.isConfigured) return
        appContext?.let { TelegramClient.initialize(it) }
    }

    /** Another try after a failed or stuck sign-in. */
    fun retryAuth() {
        if (!TelegramConfig.isConfigured) return
        appContext?.let { ctx -> if (TelegramClient.authState.value is TelegramAuthState.Idle) TelegramClient.initialize(ctx) else TelegramClient.retry() }
    }

    fun requestQrCode() = TelegramClient.requestQrCode()
    fun submitPhone(phone: String) = TelegramClient.submitPhone(phone)
    fun submitCode(code: String) = TelegramClient.submitCode(code)
    fun submitPassword(password: String) = TelegramClient.submitPassword(password)

    fun disconnect() {
        TelegramClient.reset()
        appContext?.let { wipeTdlibFiles(it) }
        runCatching { com.nuvio.tv.features.telegram.live.TelegramLive.clear() }
    }

    private fun wipeTdlibFiles(context: Context) {
        sessionMarker(context).delete()
        File(context.filesDir, "tdlib").deleteRecursively()
        File(context.filesDir, LEGACY_FILES_DIR).deleteRecursively()
        tdlibFilesDir(context).deleteRecursively()
        Log.d(TAG, "Wiped TDLib session and files")
    }

    fun getCacheSize(): Long {
        val ctx = appContext ?: return 0L
        val dir = tdlibFilesDir(ctx)
        return if (dir.exists()) dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else 0L
    }

    /** Drops downloaded Telegram videos (the one playing now included). Returns the bytes freed. */
    fun clearCache(): Long {
        val ctx = appContext ?: return 0L
        runCatching { TelegramStreamingProxy.dropLastStreamed() }
        return clearStreamedMedia(ctx)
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
                val video = toVideoMessage(msg) ?: continue
                if (seen.add(video.fileName to video.fileSize)) results.add(video)
            }
        }

        return results
    }

    /** Queries already sent to Telegram's public post search this run: id list of what came back. */
    private val publicPostCache = java.util.concurrent.ConcurrentHashMap<String, List<TelegramVideoMessage>>()

    /**
     * ShontiNuvio: video posts from ALL public Telegram channels, not only the chats the user joined
     * (Telegram's "search public posts"). Telegram gives a few free searches a day; this only runs when
     * a free search is left (or the query is cached) and never pays Stars (starCount = 0). Each query is sent once per run.
     */
    suspend fun searchPublicVideoPosts(query: String, limit: Int = 50): List<TelegramVideoMessage> {
        if (!isAuthenticated()) return emptyList()
        val key = query.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        publicPostCache[key]?.let { return it }
        val limits = tryRequest(TdApi.GetPublicPostSearchLimits(query)) as? TdApi.PublicPostSearchLimits
            ?: return emptyList()
        // Free when Telegram cached the query (isCurrentQueryFree) or a free search is left today
        // (remainingFreeQueryCount > 0). starCount stays 0, so nothing is ever paid.
        if (!limits.isCurrentQueryFree && limits.remainingFreeQueryCount <= 0) {
            Log.d(TAG, "Public post search skipped: no free query left (next in ${limits.nextFreeQueryIn}s)")
            return emptyList()
        }
        val found = tryRequest(TdApi.SearchPublicPosts(query, "", limit, 0L)) as? TdApi.FoundPublicPosts
            ?: return emptyList()
        val videos = found.messages.mapNotNull { toVideoMessage(it) }
            .distinctBy { it.fileName to it.fileSize }
            .map { it.copy(isPublicPost = true) }
        publicPostCache[key] = videos
        Log.d(TAG, "Public post search '$query': ${found.messages.size} posts, ${videos.size} videos")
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
                date = msg.date,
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
            date = msg.date,
        )
        else -> null
    }

    private val chatTitleCache = java.util.concurrent.ConcurrentHashMap<Long, String>()

    /** The chat's or channel's name, for the stream card (cached for the run; blank when unknown). */
    suspend fun chatTitle(chatId: Long): String {
        chatTitleCache[chatId]?.let { return it }
        val title = (tryRequest(TdApi.GetChat(chatId)) as? TdApi.Chat)?.title.orEmpty()
        if (title.isNotBlank()) chatTitleCache[chatId] = title
        return title
    }

    /** Chats and channels the user is in (and public ones) whose name contains [query]: id to title. */
    suspend fun findChatsByTitle(query: String, limit: Int = 20): List<Pair<Long, String>> {
        if (!isAuthenticated()) return emptyList()
        val ids = LinkedHashSet<Long>()
        for (request in listOf(TdApi.SearchChats(query, limit), TdApi.SearchChatsOnServer(query, limit))) {
            val chats = tryRequest(request) as? TdApi.Chats ?: continue
            chats.chatIds.forEach { ids.add(it) }
        }
        return ids.mapNotNull { id ->
            (tryRequest(TdApi.GetChat(id)) as? TdApi.Chat)?.let { id to it.title }
        }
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

    fun getStreamUrl(fileId: Int): String = TelegramStreamingProxy.getUrl(fileId)
}
