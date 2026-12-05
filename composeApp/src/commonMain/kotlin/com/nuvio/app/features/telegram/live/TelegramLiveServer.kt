package com.nuvio.app.features.telegram.live

import co.touchlab.kermit.Logger
import com.nuvio.app.features.livetv.LiveTvChannel

/** The local HTTP server (127.0.0.1 only) that plays Telegram broadcasts; ktor on both platforms. */
internal expect object TelegramLiveServer {
    /** The port it listens on (a fixed one when free, so channel links stay the same between launches). */
    val port: Int
    fun start()
}

internal class TgLiveResponse(
    val status: Int,
    val contentType: String = "text/plain; charset=utf-8",
    val body: ByteArray = ByteArray(0),
    val cacheControl: String? = null,
)

/**
 * ShontiNuvio: what the local server answers (shared by the Android and iPhone servers).
 *
 *  /tglive/{chatId}/index.m3u8               one channel's live HLS playlist (joins its broadcast)
 *  /tglive/{chatId}/{session}/{file}         its segments
 *  /tglive/{chatId}/logo.jpg                 its photo
 */
internal object TelegramLiveHttp {
    const val PREFERRED_PORT = 37_887
    /** Under the player's read timeout: a 503 makes it ask again while the broadcast is still starting. */
    private const val READY_TIMEOUT_MS = 6_000L
    private val log = Logger.withTag("TelegramLive")

    fun channelUrl(chatId: Long) = "http://127.0.0.1:${TelegramLiveServer.port}/tglive/$chatId/index.m3u8"
    fun logoUrl(chatId: Long) = "http://127.0.0.1:${TelegramLiveServer.port}/tglive/$chatId/logo.jpg"

    suspend fun handle(path: String): TgLiveResponse {
        val parts = path.trim('/').split('/')
        if (parts.size < 3 || parts[0] != "tglive") return TgLiveResponse(404)
        val chatId = parts[1].toLongOrNull() ?: return TgLiveResponse(404)
        return when {
            parts.size == 3 && parts[2] == "index.m3u8" -> playlist(chatId)
            parts.size == 3 && parts[2] == "logo.jpg" -> {
                val bytes = runCatching { TelegramLive.photo(chatId) }.getOrNull() ?: return TgLiveResponse(404)
                TgLiveResponse(200, "image/jpeg", bytes, "max-age=86400")
            }
            parts.size == 4 -> {
                val session = TelegramLive.existingSession(chatId)
                val bytes = session?.takeIf { it.id == parts[2] }?.asset(parts[3]) ?: return TgLiveResponse(404)
                TgLiveResponse(200, if (parts[3].endsWith(".mp4")) "video/mp4" else "video/iso.segment", bytes)
            }
            else -> TgLiveResponse(404)
        }
    }

    private suspend fun playlist(chatId: Long): TgLiveResponse {
        // The Telegram screen plays broadcasts even when the Live TV group is switched off.
        if (!TelegramLive.isSupported || !(TelegramLivePlatform.isSignedIn() || TelegramLivePlatform.hasSession())) {
            return TgLiveResponse(404)
        }
        val session = TelegramLive.session(chatId)
        if (!session.awaitReady(READY_TIMEOUT_MS)) {
            val reason = session.failure ?: "Not ready"
            if (session.failure != null) session.stop()
            log.w { "Live broadcast of $chatId not playable: $reason" }
            return TgLiveResponse(503, body = "Telegram live broadcast unavailable: $reason".encodeToByteArray())
        }
        val text = session.playlist() ?: return TgLiveResponse(503)
        return TgLiveResponse(200, "application/vnd.apple.mpegurl", text.encodeToByteArray(), "no-cache")
    }
}

/** The Telegram channels as Live TV channels (the "טלגרם לייב" group); a red dot marks the ones live now. */
suspend fun TelegramLive.liveTvChannels(): List<LiveTvChannel> {
    if (!isShownInLiveTv) return emptyList()
    start()
    return runCatching { playlistChannels() }.getOrDefault(emptyList()).map { channel ->
        LiveTvChannel(
            id = "tg${channel.chatId}",
            name = (if (channel.state == TelegramLive.State.Live) "🔴 " else "") + channel.title.replace('\n', ' '),
            streamUrl = TelegramLiveHttp.channelUrl(channel.chatId),
            logoUrl = TelegramLiveHttp.logoUrl(channel.chatId),
            group = TelegramLive.GROUP,
            playlistId = TelegramLive.PLAYLIST_ID,
            playlistName = TelegramLive.GROUP,
            streamType = "hls",
        )
    }
}
