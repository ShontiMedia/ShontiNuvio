package com.nuvio.app.features.telegram

/** A video file in a Telegram message (shared by Android and iPhone; the common channel fallback uses it). */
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
    /** Found by the search across all public Telegram channels, not in the viewer's own chats. */
    val isPublicPost: Boolean = false,
)
