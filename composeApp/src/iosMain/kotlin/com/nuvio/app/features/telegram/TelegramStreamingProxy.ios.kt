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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.atomicfu.atomic
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import kotlin.random.Random

/** Local HTTP server (127.0.0.1) that streams a Telegram file to the player while TDLib downloads it. */
object TelegramStreamingProxy {
    private val log = Logger.withTag("TelegramProxy")
    private const val CHUNK_SIZE = 2 * 1024 * 1024
    private const val PREFETCH_SIZE = 20 * 1024 * 1024L
    private const val DOWNLOAD_TIMEOUT_MS = 30_000L
    private const val DOWNLOAD_PRIORITY = 32
    private const val POLL_INTERVAL_MS = 100L
    /**
     * ShontiNuvio: most disk one streamed video may hold. TDLib keeps every part it downloaded until the file
     * is deleted, so a long movie with seeks could fill the phone. Past this size the parts already played are
     * dropped and the download goes on from where the viewer is now.
     */
    private const val DISK_CAP_BYTES = 100L * 1024 * 1024
    /** Guards trims and reads: a trim never deletes bytes while another range request reads them. */
    private val trimLock = Mutex()
    /** The readers of one file (picture, index, subtitles, thumbnails) take turns on its download. */
    private val fileTurns = TelegramFileTurns(POLL_INTERVAL_MS, DOWNLOAD_TIMEOUT_MS)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var port: Int = 0
    private var server: io.ktor.server.engine.EmbeddedServer<*, *>? = null
    private var lastStreamedFileId: Int? = null
    /** Player reads in progress; while one runs the server is alive (the app was not suspended). */
    private val activeRequests = atomic(0)
    private var foregroundObserverAdded = false

    /** ShontiNuvio: a fixed port first, so links saved by an earlier launch keep working. */
    private const val PREFERRED_PORT = 37_886
    /** Names this launch in our links (TDLib file ids are only good for the launch that made them). */
    private val launchToken = Random.nextLong(1L shl 40, Long.MAX_VALUE).toString(36)

    fun start() {
        if (server != null) return
        addForegroundObserver()
        // The port used before (after a restart), then the fixed one, then a few random ones.
        val candidates = (listOf(port, PREFERRED_PORT).filter { it > 0 } + List(4) { Random.nextInt(32_000, 60_000) }).distinct()
        for (candidate in candidates) {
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

    /**
     * ShontiNuvio: iPhone takes back the listening socket of a suspended app, so after the app was in the
     * background the player got "Connection to tcp://127.0.0.1:PORT failed: Connection refused". Coming back to
     * the front we open the server again (same port when free), unless a video is reading from it right now.
     */
    fun restartIfIdle() {
        if (server == null || activeRequests.value > 0) return
        val old = server
        server = null
        runCatching { old?.stop(0, 500) }
        start()
        log.d { "Streaming proxy reopened on port $port after the app came back" }
    }

    private fun addForegroundObserver() {
        if (foregroundObserverAdded) return
        foregroundObserverAdded = true
        NSNotificationCenter.defaultCenter.addObserverForName(
            name = UIApplicationWillEnterForegroundNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            runCatching { restartIfIdle() }
            runCatching { com.nuvio.app.features.telegram.live.TelegramLiveServer.restartIfIdle() }
        }
    }

    private fun io.ktor.server.routing.Route.fileRoute() {
        get("/file/{fileId}") {
            val linkFileId = call.parameters["fileId"]?.toIntOrNull()
            if (linkFileId == null) {
                call.respond(HttpStatusCode.BadRequest)
                return@get
            }
            // A link saved in an earlier launch (Continue watching, last link): find the file again by its remote id.
            val remoteId = call.request.queryParameters["r"]
            val fileId = if (!remoteId.isNullOrBlank() && call.request.queryParameters["s"] != launchToken) {
                fileIdForRemote(remoteId) ?: linkFileId
            } else {
                linkFileId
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
            val (start, end) = telegramByteRange(rangeStart, rangeEnd, totalSize) ?: run {
                call.response.header(HttpHeaders.ContentRange, "bytes */$totalSize")
                call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
                return@get
            }
            call.response.header(HttpHeaders.AcceptRanges, "bytes")
            call.response.header(HttpHeaders.ContentRange, "bytes $start-$end/$totalSize")
            val status = if (rangeHeader != null) HttpStatusCode.PartialContent else HttpStatusCode.OK
            activeRequests.incrementAndGet()
            try {
                // ShontiNuvio: the length goes to Ktor itself. As a hand-written header Ktor also added
                // "Transfer-Encoding: chunked", and the seek-bar picture reader (which asks for 1 MB at a time)
                // took the end of each answer for the end of the file: no pictures for Telegram.
                call.respondBytesWriter(
                    contentType = ContentType.Video.Any,
                    status = status,
                    contentLength = end - start + 1,
                ) {
                    var offset = start
                    while (offset <= end) {
                        val chunk = minOf(CHUNK_SIZE.toLong(), end - offset + 1).toInt()
                        val bytes = downloadChunk(fileId, offset, chunk, window = minOf(PREFETCH_SIZE, end - offset + 1))
                        // Hang up: ending normally would leave the reader waiting for the promised bytes.
                        if (bytes == null || bytes.isEmpty()) throw IOException("Telegram bytes at $offset did not arrive")
                        writeFully(bytes)
                        offset += bytes.size
                    }
                }
            } finally {
                activeRequests.decrementAndGet()
            }
        }
    }

    fun getUrl(fileId: Int, remoteId: String = ""): String {
        if (server == null) start()
        return TelegramLocalUrls.fileUrl(port, fileId, remoteId, launchToken)
    }

    /** ShontiNuvio: a local link (maybe from an earlier launch) on the server that runs now. */
    fun refreshUrl(url: String): String {
        if (server == null) start()
        return TelegramLocalUrls.withPort(url, port)
    }

    private suspend fun fileIdForRemote(remoteId: String): Int? {
        val file = runCatching {
            TelegramClient.sendRequest(buildJsonObject {
                put("@type", "getRemoteFile"); put("remote_file_id", remoteId)
            })
        }.getOrNull() ?: return null
        return file.str("id")?.toIntOrNull()?.takeIf { it > 0 }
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

    /**
     * ShontiNuvio: keeps one streamed video under [DISK_CAP_BYTES]. When TDLib holds more than that and the
     * bytes at [offset] are not on disk yet, the local copy is deleted (the file id stays valid) so the next
     * download starts fresh from the viewer's position.
     */
    private suspend fun trimIfOverCap(fileId: Int, offset: Long, limit: Int) {
        trimLock.withLock {
            val local = getFile(fileId)?.obj("local") ?: return
            val onDisk = local["downloaded_size"].asLong() ?: 0L
            if (onDisk <= DISK_CAP_BYTES) return
            val partReady = runCatching {
                TelegramClient.sendRequest(buildJsonObject {
                    put("@type", "getFileDownloadedPrefixSize"); put("file_id", fileId); put("offset", offset)
                })?.get("size").asLong()
            }.getOrNull() ?: 0L
            if (partReady >= limit) return
            log.d { "Trimming streamed file $fileId: ${onDisk / (1024 * 1024)} MB on disk, reading at $offset" }
            deleteFile(fileId)
        }
    }

    /** [window]: how far ahead TDLib may download, never past the range asked for. */
    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun downloadChunk(fileId: Int, offset: Long, limit: Int, window: Long): ByteArray? {
        val turns = fileTurns.of(fileId)
        val download = TdlibDownload(fileId)
        // A parallel range request can trim the file between our poll and our read: download once more.
        repeat(2) {
            if (!turns.awaitReady(download, offset, limit, window)) return null
            val part = trimLock.withLock {
                runCatching {
                    TelegramClient.sendRequest(buildJsonObject {
                        put("@type", "readFilePart"); put("file_id", fileId); put("offset", offset); put("count", limit.toLong())
                    })
                }.getOrNull()
            }
            part?.str("data")
                ?.let { data -> runCatching { Base64.decode(data) }.getOrNull() }
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
        }
        return null
    }

    private class TdlibDownload(private val fileId: Int) : TelegramFileDownload {
        override suspend fun readyFrom(offset: Long): Long {
            // From our own position: downloaded_prefix_size counts from wherever the last reader moved the download.
            val ready = runCatching {
                TelegramClient.sendRequest(buildJsonObject {
                    put("@type", "getFileDownloadedPrefixSize"); put("file_id", fileId); put("offset", offset)
                })?.get("size").asLong()
            }.getOrNull() ?: 0L
            if (ready > 0L) return ready
            val local = getFile(fileId)?.obj("local")
            return if (local?.str("is_downloading_completed") == "true") Long.MAX_VALUE else 0L
        }

        override suspend fun download(offset: Long, window: Long) {
            runCatching {
                TelegramClient.sendRequest(buildJsonObject {
                    put("@type", "downloadFile")
                    put("file_id", fileId)
                    put("priority", DOWNLOAD_PRIORITY)
                    put("offset", offset)
                    put("limit", window)
                    put("synchronous", false)
                }, DOWNLOAD_TIMEOUT_MS)
            }
        }

        override suspend fun beforeDownload(offset: Long, limit: Int) = trimIfOverCap(fileId, offset, limit)
    }

    private fun parseRange(header: String?): Pair<Long?, Long?> {
        if (header == null) return null to null
        val parts = header.removePrefix("bytes=").split("-")
        return parts.getOrNull(0)?.toLongOrNull() to parts.getOrNull(1)?.toLongOrNull()
    }
}
