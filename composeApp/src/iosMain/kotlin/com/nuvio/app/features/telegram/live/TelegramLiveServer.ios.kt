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
import kotlin.random.Random

internal actual object TelegramLiveServer {
    private val log = Logger.withTag("TelegramLive")
    private var currentPort: Int = TelegramLiveHttp.PREFERRED_PORT
    actual val port: Int get() = currentPort
    private var server: io.ktor.server.engine.EmbeddedServer<*, *>? = null

    /** When the last request came in (a playing broadcast asks every few seconds). */
    private var lastRequestMs = 0L

    /**
     * ShontiNuvio: iPhone takes back the listening socket while the app is suspended; reopen it when the app
     * comes back, unless a broadcast is playing from it right now (then it was never suspended).
     */
    fun restartIfIdle() {
        if (server == null) return
        if (com.nuvio.app.features.streams.epochMs() - lastRequestMs < 10_000L) return
        val old = server
        server = null
        runCatching { old?.stop(0, 500) }
        start()
    }

    actual fun start() {
        if (server != null) return
        // The fixed port first (channel links stay the same between launches), then a few random ones.
        val candidates = (listOf(currentPort, TelegramLiveHttp.PREFERRED_PORT) + List(4) { Random.nextInt(32_000, 60_000) }).distinct()
        for (candidate in candidates) {
            val started = runCatching {
                embeddedServer(CIO, port = candidate, host = "127.0.0.1") {
                    routing {
                        get("/tglive/{...}") {
                            lastRequestMs = com.nuvio.app.features.streams.epochMs()
                            val response = TelegramLiveHttp.handle(call.request.path())
                            response.cacheControl?.let { call.response.header(HttpHeaders.CacheControl, it) }
                            call.respondBytes(
                                response.body,
                                ContentType.parse(response.contentType),
                                HttpStatusCode.fromValue(response.status),
                            )
                        }
                    }
                }.also { it.start(wait = false) }
            }.onFailure { log.w(it) { "Live server port $candidate failed" } }.getOrNull()
            if (started != null) {
                server = started
                currentPort = candidate
                log.d { "Live server on port $candidate" }
                return
            }
        }
    }
}
