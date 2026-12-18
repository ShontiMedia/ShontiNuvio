package com.nuvio.tv.features.telegram

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.drinkless.tdlib.TdApi
import com.nuvio.tv.shonti.heEn

/**
 * ShontiNuvio: what the Telegram screen reads from the viewer's own account: their channels and groups (with unread
 * counts), the videos of one channel, and a search of video posts across all their chats. Live states come from
 * TelegramLive and series from the Telegram series store; this only adds the parts those do not cover.
 */
object TelegramHub {
    private const val TAG = "TelegramHub"
    private const val REQUEST_TIMEOUT_MS = 20_000L
    private const val PAGE = 50

    data class HubChannel(
        val chatId: Long,
        val title: String,
        val isChannel: Boolean,
        val unread: Int,
        val lastMessageDate: Int
    )

    data class HubVideo(
        val chatId: Long,
        val chatTitle: String,
        val messageId: Long,
        val title: String,
        val caption: String,
        val date: Int,
        val sizeBytes: Long,
        val durationSec: Int,
        val fileId: Int
    )

    val isReady: Boolean get() = TelegramRepository.isAuthenticated()

    /** The viewer's channels and groups (main list, then archived), the ones with new posts first. */
    suspend fun channels(): List<HubChannel> {
        if (!isReady) return emptyList()
        val ids = LinkedHashSet<Long>()
        for (list in listOf<TdApi.ChatList>(TdApi.ChatListMain(), TdApi.ChatListArchive())) {
            request(TdApi.LoadChats(list, 300))
            (request(TdApi.GetChats(list, 500)) as? TdApi.Chats)?.chatIds?.forEach { ids += it }
        }
        return ids.mapNotNull { id ->
            val chat = request(TdApi.GetChat(id)) as? TdApi.Chat ?: return@mapNotNull null
            val isChannel = when (val type = chat.type) {
                is TdApi.ChatTypeSupergroup -> type.isChannel
                is TdApi.ChatTypeBasicGroup -> false
                else -> return@mapNotNull null
            }
            HubChannel(chat.id, chat.title, isChannel, chat.unreadCount, chat.lastMessage?.date ?: 0)
        }.sortedWith(compareByDescending<HubChannel> { it.unread > 0 }.thenByDescending { it.lastMessageDate })
    }

    /** The newest video posts of [chatId] (videos and video files), newest first. */
    suspend fun channelVideos(chatId: Long, chatTitle: String, limit: Int = PAGE): List<HubVideo> {
        if (!isReady) return emptyList()
        ensureChat(chatId)
        val found = LinkedHashMap<Long, HubVideo>()
        for (filter in listOf<TdApi.SearchMessagesFilter>(TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterDocument())) {
            val page = request(TdApi.SearchChatMessages().also { req ->
                req.chatId = chatId
                req.query = ""
                req.fromMessageId = 0
                req.offset = 0
                req.limit = limit
                req.filter = filter
            }) as? TdApi.FoundChatMessages ?: continue
            page.messages.forEach { message -> video(message, chatTitle)?.let { found[message.id] = it } }
        }
        return found.values.sortedByDescending { it.date }.take(limit)
    }

    /** Video posts across all of the viewer's chats that match [query]; public channels when none. */
    suspend fun search(query: String): List<HubVideo> {
        if (!isReady || query.isBlank()) return emptyList()
        val titles = HashMap<Long, String>()
        return runCatching {
            // ShontiNuvio: nothing in the viewer's chats: one free search across all public channels.
            TelegramRepository.searchVideoMessages(query.trim(), 60)
                .ifEmpty { TelegramRepository.searchPublicVideoPosts(query.trim(), 60) }
        }
            .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "Search failed", it) }
            .getOrDefault(emptyList())
            .map { message ->
                val chatTitle = titles.getOrPut(message.chatId) {
                    (request(TdApi.GetChat(message.chatId)) as? TdApi.Chat)?.title.orEmpty()
                }
                HubVideo(
                    chatId = message.chatId,
                    chatTitle = if (message.isPublicPost) "🌐 " + chatTitle.ifBlank { com.nuvio.tv.shonti.heEn("ערוץ ציבורי", "Public channel") } else chatTitle,
                    messageId = message.messageId,
                    title = titleOf(message.fileName, message.caption),
                    caption = message.caption,
                    date = 0,
                    sizeBytes = message.fileSize,
                    durationSec = message.duration,
                    fileId = message.fileId
                )
            }
    }

    /** The local link the player plays [video] from. */
    fun streamUrl(video: HubVideo): String = TelegramRepository.getStreamUrl(video.fileId)

    private fun video(message: TdApi.Message, chatTitle: String): HubVideo? = when (val content = message.content) {
        is TdApi.MessageVideo -> HubVideo(
            chatId = message.chatId,
            chatTitle = chatTitle,
            messageId = message.id,
            title = titleOf(content.video.fileName.orEmpty(), content.caption?.text.orEmpty()),
            caption = content.caption?.text.orEmpty(),
            date = message.date,
            sizeBytes = content.video.video.size,
            durationSec = content.video.duration,
            fileId = content.video.video.id
        )
        is TdApi.MessageDocument -> {
            val document = content.document
            val name = document.fileName.orEmpty()
            val isVideo = document.mimeType.orEmpty().startsWith("video/") ||
                document.mimeType == "application/x-matroska" || VIDEO_EXTENSION.containsMatchIn(name)
            if (!isVideo) null else HubVideo(
                chatId = message.chatId,
                chatTitle = chatTitle,
                messageId = message.id,
                title = titleOf(name, content.caption?.text.orEmpty()),
                caption = content.caption?.text.orEmpty(),
                date = message.date,
                sizeBytes = document.document.size,
                durationSec = 0,
                fileId = document.document.id
            )
        }
        else -> null
    }

    /** The caption's first line when it has one, else the file name without its extension. */
    private fun titleOf(fileName: String, caption: String): String {
        val line = caption.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        if (line != null) return line.take(90)
        return fileName.substringBeforeLast('.').replace('.', ' ').replace('_', ' ').trim().ifEmpty { heEn("וידאו", "Video") }
    }

    /** TDLib keeps no chat database here, so after a restart a chat is unknown until the chat list is loaded. */
    private suspend fun ensureChat(chatId: Long) {
        if (request(TdApi.GetChat(chatId)) is TdApi.Chat) return
        for (list in listOf<TdApi.ChatList>(TdApi.ChatListMain(), TdApi.ChatListArchive())) {
            request(TdApi.LoadChats(list, 300))
            request(TdApi.GetChats(list, 500))
            if (request(TdApi.GetChat(chatId)) is TdApi.Chat) return
        }
    }

    private suspend fun request(function: TdApi.Function<out TdApi.Object>): TdApi.Object? =
        try {
            TelegramClient.sendRequest(function, REQUEST_TIMEOUT_MS)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }

    private val VIDEO_EXTENSION = Regex("""\.(mkv|mp4|avi|mov|m4v|ts|webm)$""", RegexOption.IGNORE_CASE)
}
