package com.nuvio.app.features.telegram.hub

import com.nuvio.app.features.telegram.TelegramClient
import com.nuvio.app.features.telegram.TelegramRepository
import org.drinkless.tdlib.TdApi

internal actual object TelegramHubPlatform {
    private suspend fun request(function: TdApi.Function<out TdApi.Object>, timeoutMs: Long = 20_000L): TdApi.Object? =
        runCatching { TelegramClient.sendRequest(function, timeoutMs) }.getOrNull()

    actual suspend fun chat(chatId: Long): TgHubChat? {
        val chat = request(TdApi.GetChat(chatId)) as? TdApi.Chat ?: return null
        val supergroup = chat.type as? TdApi.ChatTypeSupergroup
        return TgHubChat(
            id = chat.id,
            title = chat.title.orEmpty(),
            isGroupOrChannel = supergroup != null || chat.type is TdApi.ChatTypeBasicGroup,
            isChannel = supergroup?.isChannel == true,
            unread = chat.unreadCount,
            lastMessageDate = chat.lastMessage?.date ?: 0,
        )
    }

    actual suspend fun chatVideos(chatId: Long, chatTitle: String, videos: Boolean, fromMessageId: Long, limit: Int): TgHubPage {
        val page = request(TdApi.SearchChatMessages().also { req ->
            req.chatId = chatId
            req.query = ""
            req.fromMessageId = fromMessageId
            req.offset = 0
            req.limit = limit
            req.filter = if (videos) TdApi.SearchMessagesFilterVideo() else TdApi.SearchMessagesFilterDocument()
        }) as? TdApi.FoundChatMessages ?: return TgHubPage(emptyList(), 0, 0L)
        val messages = page.messages.orEmpty()
        return TgHubPage(messages.mapNotNull { video(it, chatTitle) }, messages.size, page.nextFromMessageId)
    }

    actual suspend fun search(query: String, limit: Int): List<TelegramHub.HubVideo> {
        val titles = HashMap<Long, String>()
        // ShontiNuvio: nothing in the viewer's chats: one free search across all public channels.
        return TelegramRepository.searchVideoMessages(query, limit)
            .ifEmpty { TelegramRepository.searchPublicVideoPosts(query, limit) }
            .map { message ->
            val chatTitle = titles.getOrPut(message.chatId) { chat(message.chatId)?.title.orEmpty() }
            TelegramHub.HubVideo(
                chatId = message.chatId,
                chatTitle = if (message.isPublicPost) "🌐 " + chatTitle.ifBlank { com.nuvio.app.shonti.heEn("ערוץ ציבורי", "Public channel") } else chatTitle,
                messageId = message.messageId,
                title = TelegramHub.titleOf(message.fileName, message.caption),
                fileName = message.fileName,
                caption = message.caption,
                date = 0,
                sizeBytes = message.fileSize,
                durationSec = message.duration,
                fileId = message.fileId,
                remoteId = message.remoteId,
            )
        }
    }

    actual fun streamUrl(fileId: Int, remoteId: String): String = TelegramRepository.getStreamUrl(fileId, remoteId)

    private fun video(message: TdApi.Message, chatTitle: String): TelegramHub.HubVideo? = when (val content = message.content) {
        is TdApi.MessageVideo -> {
            val name = content.video.fileName.orEmpty()
            val caption = content.caption?.text.orEmpty()
            TelegramHub.HubVideo(
                chatId = message.chatId,
                chatTitle = chatTitle,
                messageId = message.id,
                title = TelegramHub.titleOf(name, caption),
                fileName = name,
                caption = caption,
                date = message.date,
                sizeBytes = content.video.video.size,
                durationSec = content.video.duration,
                fileId = content.video.video.id,
                remoteId = content.video.video.remote?.id.orEmpty(),
            )
        }
        is TdApi.MessageDocument -> {
            val document = content.document
            val name = document.fileName.orEmpty()
            val caption = content.caption?.text.orEmpty()
            if (!TelegramHub.isVideoDocument(document.mimeType.orEmpty(), name)) null else TelegramHub.HubVideo(
                chatId = message.chatId,
                chatTitle = chatTitle,
                messageId = message.id,
                title = TelegramHub.titleOf(name, caption),
                fileName = name,
                caption = caption,
                date = message.date,
                sizeBytes = document.document.size,
                durationSec = 0,
                fileId = document.document.id,
                remoteId = document.document.remote?.id.orEmpty(),
            )
        }
        else -> null
    }
}
