package com.nuvio.app.features.telegram

import co.touchlab.kermit.Logger
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random

/** Local HTTP server (127.0.0.1) that streams a Telegram file to the player while TDLib downloads it. */
object TelegramStreamingProxy {
    private val log = Logger.withTag("TelegramProxy")
    private const val CHUNK_SIZE = 2 * 1024 * 1024
    private const val PREFETCH_SIZE = 20 * 1024 * 1024L
    private const val DOWNLOAD_TIMEOUT_MS = 30_000L
    private const val DOWNLOAD_PRIORITY = 32
    private const val POLL_INTERVAL_MS = 100L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var port: Int = 0
    private var server: io.ktor.server.engine.EmbeddedServer<*, *>? = null
    private var lastStreamedFileId: Int? = null

    fun start() {
        if (server != null) return
        repeat(5) {
            val candidate = Random.nextInt(32_000, 60_000)
            val started = runCatching {
                embeddedServer(CIO, port = candidate, host = "127.0.0.1") { routing { fileRoute() } }
                    .also { it.start(wait = false) }
            }.onFailure { log.w(it) { "Proxy port $candidate failed" } }.getOrNull()
            if (started != null) {
                server = started
                port = candidate
                log.d { "Streaming proxy started on port $port" }
                return
            }
        }
    }

    private fun io.ktor.server.routing.Route.fileRoute() {
        get("/file/{fileId}") {
            val fileId = call.parameters["fileId"]?.toIntOrNull()
            if (fileId == null) {
                call.respond(HttpStatusCode.BadRequest)
                return@get
            }
            val prev = lastStreamedFileId
            if (prev != null && prev != fileId) scope.launch { deleteFile(prev) }
            lastStreamedFileId = fileId

            val rangeHeader = call.request.headers[HttpHeaders.Range]
            val (rangeStart, rangeEnd) = parseRange(rangeHeader)
            val totalSize = getFileSize(fileId)
            if (totalSize <= 0L) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }
            val start = rangeStart ?: 0L
            val end = rangeEnd ?: (totalSize - 1L)
            call.response.header(HttpHeaders.ContentLength, (end - start + 1).toString())
            call.response.header(HttpHeaders.AcceptRanges, "bytes")
            call.response.header(HttpHeaders.ContentRange, "bytes $start-$end/$totalSize")
            val status = if (rangeHeader != null) HttpStatusCode.PartialContent else HttpStatusCode.OK
            call.respondBytesWriter(contentType = ContentType.Video.Any, status = status) {
                var offset = start
                while (offset <= end) {
                    val chunk = minOf(CHUNK_SIZE.toLong(), end - offset + 1).toInt()
                    val bytes = downloadChunk(fileId, offset, chunk)
                    if (bytes == null || bytes.isEmpty()) break
                    writeFully(bytes)
                    offset += bytes.size
                }
            }
        }
    }

    fun getUrl(fileId: Int): String {
        if (server == null) start()
        return "http://127.0.0.1:$port/file/$fileId"
    }

    private suspend fun deleteFile(fileId: Int) {
        runCatching {
            TelegramClient.sendRequest(buildJsonObject {
                put("@type", "cancelDownloadFile"); put("file_id", fileId); put("only_if_pending", false)
            })
        }
        runCatching { TelegramClient.sendRequest(buildJsonObject { put("@type", "deleteFile"); put("file_id", fileId) }) }
    }

    private suspend fun getFile(fileId: Int): JsonObject? = runCatching {
        TelegramClient.sendRequest(buildJsonObject { put("@type", "getFile"); put("file_id", fileId) })
    }.getOrNull()

    private suspend fun getFileSize(fileId: Int): Long {
        val file = getFile(fileId) ?: return 0L
        return file["size"].asLong()?.takeIf { it > 0 } ?: file["expected_size"].asLong() ?: 0L
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun downloadChunk(fileId: Int, offset: Long, limit: Int): ByteArray? {
        runCatching {
            TelegramClient.sendRequest(buildJsonObject {
                put("@type", "downloadFile")
                put("file_id", fileId)
                put("priority", DOWNLOAD_PRIORITY)
                put("offset", offset)
                put("limit", PREFETCH_SIZE)
                put("synchronous", false)
            }, DOWNLOAD_TIMEOUT_MS)
        }
        val ready = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
            var done = false
            while (!done) {
                val local = getFile(fileId)?.obj("local")
                done = local != null && (local.str("is_downloading_completed") == "true" ||
                    (local["downloaded_prefix_size"].asLong() ?: 0L) >= limit)
                if (!done) delay(POLL_INTERVAL_MS)
            }
            true
        }
        if (ready != true) return null
        val part = runCatching {
            TelegramClient.sendRequest(buildJsonObject {
                put("@type", "readFilePart"); put("file_id", fileId); put("offset", offset); put("count", limit.toLong())
            })
        }.getOrNull() ?: return null
        val data = part.str("data") ?: return null
        return runCatching { Base64.decode(data) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun parseRange(header: String?): Pair<Long?, Long?> {
        if (header == null) return null to null
        val parts = header.removePrefix("bytes=").split("-")
        return parts.getOrNull(0)?.toLongOrNull() to parts.getOrNull(1)?.toLongOrNull()
    }
}
