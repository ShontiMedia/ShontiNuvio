package com.nuvio.app.features.telegram.hub

/** A chat as the Telegram screen needs it. */
internal data class TgHubChat(
    val id: Long,
    val title: String,
    /** A channel or a group. */
    val isGroupOrChannel: Boolean,
    val isChannel: Boolean,
    val unread: Int,
    val lastMessageDate: Int,
)

/** One page of a chat's posts: the video ones, how many posts were read and where the next page starts (0 = end). */
internal class TgHubPage(val videos: List<TelegramHub.HubVideo>, val read: Int, val nextFromMessageId: Long)

/**
 * ShontiNuvio: the TDLib calls the Telegram screen needs on top of Telegram live's. Android goes through the
 * typed TDLib Java API, iPhone through TDLib's JSON interface; both use the viewer's own session.
 */
internal expect object TelegramHubPlatform {
    suspend fun chat(chatId: Long): TgHubChat?

    /** Posts of [chatId] older than [fromMessageId] (0 = newest): videos when [videos], else documents (video files kept). */
    suspend fun chatVideos(chatId: Long, chatTitle: String, videos: Boolean, fromMessageId: Long, limit: Int): TgHubPage

    /** Video posts across all chats matching [query]. */
    suspend fun search(query: String, limit: Int): List<TelegramHub.HubVideo>

    fun streamUrl(fileId: Int, remoteId: String): String
}
