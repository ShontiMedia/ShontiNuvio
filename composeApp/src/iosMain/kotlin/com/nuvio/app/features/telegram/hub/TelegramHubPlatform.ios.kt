package com.nuvio.app.features.telegram.hub

import com.nuvio.app.features.telegram.TelegramClient
import com.nuvio.app.features.telegram.TelegramRepository
import com.nuvio.app.features.telegram.asLong
import com.nuvio.app.features.telegram.obj
import com.nuvio.app.features.telegram.str
import com.nuvio.app.features.telegram.type
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** iPhone: the same TDLib calls as Android, over TDLib's JSON interface. */
internal actual object TelegramHubPlatform {
    private suspend fun request(request: JsonObject, timeoutMs: Long = 20_000L): JsonObject? =
        runCatching { TelegramClient.sendRequest(request, timeoutMs) }.getOrNull()

    actual suspend fun chat(chatId: Long): TgHubChat? {
        val chat = request(buildJsonObject { put("@type", "getChat"); put("chat_id", chatId) }) ?: return null
        if (chat.type != "chat") return null
        val type = chat.obj("type")
        val isSupergroup = type?.type == "chatTypeSupergroup"
        return TgHubChat(
            id = chat["id"].asLong() ?: chatId,
            title = chat.str("title").orEmpty(),
            isGroupOrChannel = isSupergroup || type?.type == "chatTypeBasicGroup",
            isChannel = isSupergroup && type?.str("is_channel") == "true",
            unread = chat["unread_count"].asLong()?.toInt() ?: 0,
            lastMessageDate = chat.obj("last_message")?.get("date").asLong()?.toInt() ?: 0,
        )
    }

    actual suspend fun chatVideos(chatId: Long, chatTitle: String, videos: Boolean, fromMessageId: Long, limit: Int): TgHubPage {
        val page = request(buildJsonObject {
            put("@type", "searchChatMessages")
            put("chat_id", chatId)
            put("query", "")
            put("from_message_id", fromMessageId)
            put("offset", 0)
            put("limit", limit)
            put("filter", buildJsonObject {
                put("@type", if (videos) "searchMessagesFilterVideo" else "searchMessagesFilterDocument")
            })
        })?.takeIf { it.type == "foundChatMessages" } ?: return TgHubPage(emptyList(), 0, 0L)
        val messages = (page["messages"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return TgHubPage(
            videos = messages.mapNotNull { video(it, chatTitle) },
            read = messages.size,
            nextFromMessageId = page["next_from_message_id"].asLong() ?: 0L,
        )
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

    private fun video(message: JsonObject, chatTitle: String): TelegramHub.HubVideo? {
        val content = message.obj("content") ?: return null
        val caption = content.obj("caption")?.str("text").orEmpty()
        val name: String
        val file: JsonObject
        val duration: Int
        when (content.type) {
            "messageVideo" -> {
                val video = content.obj("video") ?: return null
                name = video.str("file_name").orEmpty()
                file = video.obj("video") ?: return null
                duration = video["duration"].asLong()?.toInt() ?: 0
            }
            "messageDocument" -> {
                val document = content.obj("document") ?: return null
                name = document.str("file_name").orEmpty()
                if (!TelegramHub.isVideoDocument(document.str("mime_type").orEmpty(), name)) return null
                file = document.obj("document") ?: return null
                duration = 0
            }
            else -> return null
        }
        return TelegramHub.HubVideo(
            chatId = message["chat_id"].asLong() ?: 0L,
            chatTitle = chatTitle,
            messageId = message["id"].asLong() ?: 0L,
            title = TelegramHub.titleOf(name, caption),
            fileName = name,
            caption = caption,
            date = message["date"].asLong()?.toInt() ?: 0,
            sizeBytes = file["size"].asLong() ?: 0L,
            durationSec = duration,
            fileId = file["id"].asLong()?.toInt() ?: 0,
            remoteId = file.obj("remote")?.str("id").orEmpty(),
        )
    }
}
