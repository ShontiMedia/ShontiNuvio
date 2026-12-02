package com.nuvio.app.features.telegram.live

import co.touchlab.kermit.Logger
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.net.InetAddress
import java.net.ServerSocket

internal actual object TelegramLiveServer {
    private val log = Logger.withTag("TelegramLive")

    @Volatile
    private var currentPort: Int = TelegramLiveHttp.PREFERRED_PORT
    actual val port: Int get() = currentPort
    private var server: io.ktor.server.engine.EmbeddedServer<*, *>? = null

    @Synchronized
    actual fun start() {
        if (server != null) return
        currentPort = if (isFree(TelegramLiveHttp.PREFERRED_PORT)) TelegramLiveHttp.PREFERRED_PORT
        else ServerSocket(0).use { it.localPort }
        server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            routing {
                get("/tglive/{...}") {
                    val response = TelegramLiveHttp.handle(call.request.path())
                    response.cacheControl?.let { call.response.header(HttpHeaders.CacheControl, it) }
                    call.respondBytes(response.body, ContentType.parse(response.contentType), HttpStatusCode.fromValue(response.status))
                }
            }
        }
        runCatching { server!!.start(wait = false) }
            .onSuccess { log.d { "Live server on port $port" } }
            .onFailure { log.w(it) { "Live server failed to start" }; server = null }
    }

    private fun isFree(port: Int): Boolean =
        runCatching { ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).use { true } }.getOrDefault(false)
}
