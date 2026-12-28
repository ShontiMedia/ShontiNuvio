package com.nuvio.tv.features.telegram.live

import android.util.Log
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.net.InetAddress
import java.net.ServerSocket

/**
 * ShontiNuvio: serves the Telegram live broadcasts to Live TV and the player, on this device only (127.0.0.1).
 * A fixed port keeps channel links the same between launches, since Live TV keeps favourites by link.
 *
 *  /tglive/playlist.m3u                      the channels, as an M3U playlist (the "טלגרם לייב" source)
 *  /tglive/{chatId}/index.m3u8               one channel's live HLS playlist (joins its broadcast)
 *  /tglive/{chatId}/{session}/{file}         its segments
 *  /tglive/{chatId}/logo.jpg                 its photo
 *
 * Other apps on the device get 403, see [TelegramLiveAccess].
 */
object TelegramLiveServer {
    private const val TAG = "TelegramLive"
    private const val PREFERRED_PORT = 37_887
    /** Under the player's read timeout (8 s): a 503 makes it ask again while the broadcast is still starting. */
    private const val READY_TIMEOUT_MS = 6_000L

    @Volatile var port: Int = PREFERRED_PORT
        private set
    private var server: io.ktor.server.engine.EmbeddedServer<*, *>? = null

    /** Starts the server on first use (see TelegramLive.initialize), so the port in the URL is the real one. */
    val playlistUrl: String get() {
        start()
        return "http://127.0.0.1:$port/tglive/playlist.m3u?${TelegramLive.access.listQuery}"
    }

    fun channelUrl(chatId: Long) = "http://127.0.0.1:$port/tglive/$chatId/index.m3u8"

    /** The headers a player needs for [url]; none when it is not one of this server's channel links. */
    fun headersFor(url: String): Map<String, String> =
        if (url.startsWith("http://127.0.0.1:$port/tglive/")) TelegramLive.access.headers else emptyMap()

    @Synchronized
    fun start() {
        if (server != null) return
        port = if (isFree(PREFERRED_PORT)) PREFERRED_PORT else ServerSocket(0).use { it.localPort }
        server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            routing {
                get("/tglive/playlist.m3u") {
                    if (!TelegramLive.access.allowsList(call.request.queryParameters[TelegramLiveAccess.QUERY])) {
                        call.respond(HttpStatusCode.Forbidden)
                        return@get
                    }
                    val channels = runCatching { TelegramLive.playlistChannels() }
                        .onFailure { Log.w(TAG, "Live channels failed", it) }
                        .getOrDefault(emptyList())
                    val lines = StringBuilder("#EXTM3U\n")
                    channels.forEach { channel ->
                        val name = (if (channel.state == TelegramLive.State.Live) "🔴 " else "") +
                            channel.title.replace(',', ' ').replace('\n', ' ')
                        lines.append("#EXTINF:-1 tvg-id=\"tg").append(channel.chatId)
                            .append("\" tvg-logo=\"http://127.0.0.1:").append(port).append("/tglive/").append(channel.chatId).append("/logo.jpg?").append(TelegramLive.access.photoQuery(channel.chatId))
                            .append("\" group-title=\"").append(TelegramLive.GROUP).append("\",").append(name).append('\n')
                            .append(channelUrl(channel.chatId)).append('\n')
                    }
                    call.respondText(lines.toString(), ContentType.parse("audio/x-mpegurl; charset=utf-8"))
                }
                get("/tglive/{chatId}/index.m3u8") {
                    if (!TelegramLive.access.allowsChannel(call.request.headers[TelegramLiveAccess.HEADER])) {
                        call.respond(HttpStatusCode.Forbidden)
                        return@get
                    }
                    val chatId = call.parameters["chatId"]?.toLongOrNull()
                    if (chatId == null || !TelegramLive.isShownInLiveTv) {
                        call.respond(HttpStatusCode.NotFound)
                        return@get
                    }
                    val session = TelegramLive.session(chatId)
                    if (!session.awaitReady(READY_TIMEOUT_MS)) {
                        val reason = session.failure ?: "Not ready"
                        if (session.failure != null) session.stop()
                        Log.w(TAG, "Live broadcast of $chatId not playable: $reason")
                        call.respondText("Telegram live broadcast unavailable: $reason", status = HttpStatusCode.ServiceUnavailable)
                        return@get
                    }
                    val playlist = session.playlist()
                    if (playlist == null) {
                        call.respond(HttpStatusCode.ServiceUnavailable)
                        return@get
                    }
                    call.response.header(HttpHeaders.CacheControl, "no-cache")
                    call.respondText(playlist, ContentType.parse("application/vnd.apple.mpegurl"))
                }
                get("/tglive/{chatId}/logo.jpg") {
                    val chatId = call.parameters["chatId"]?.toLongOrNull()
                    if (chatId == null || !TelegramLive.access.allowsPhoto(chatId, call.request.queryParameters[TelegramLiveAccess.QUERY])) {
                        call.respond(HttpStatusCode.Forbidden)
                        return@get
                    }
                    val file = runCatching { TelegramLive.photo(chatId) }.getOrNull()
                    if (file == null) {
                        call.respond(HttpStatusCode.NotFound)
                        return@get
                    }
                    call.response.header(HttpHeaders.CacheControl, "max-age=86400")
                    call.respondBytes(file.readBytes(), ContentType.Image.JPEG)
                }
                get("/tglive/{chatId}/{session}/{file}") {
                    val chatId = call.parameters["chatId"]?.toLongOrNull()
                    val session = chatId?.let { TelegramLive.existingSession(it) }
                    val bytes = session?.takeIf { it.id == call.parameters["session"] }?.asset(call.parameters["file"].orEmpty())
                    if (bytes == null) {
                        call.respond(HttpStatusCode.NotFound)
                        return@get
                    }
                    val type = if (call.parameters["file"].orEmpty().endsWith(".mp4")) "video/mp4" else "video/iso.segment"
                    call.respondBytes(bytes, ContentType.parse(type))
                }
            }
        }
        runCatching { server!!.start(wait = false) }
            .onSuccess { Log.d(TAG, "Live server on port $port") }
            .onFailure { Log.w(TAG, "Live server failed to start", it); server = null }
    }

    private fun isFree(port: Int): Boolean =
        runCatching { ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { true } }.getOrDefault(false)
}
