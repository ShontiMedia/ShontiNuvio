package com.nuvio.app.features.telegram

import co.touchlab.kermit.Logger
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.net.ServerSocket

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
    @Volatile private var lastStreamedFileId: Int? = null
    /** Names this launch in our links (TDLib file ids are only good for the launch that made them). */
    private val launchToken = kotlin.random.Random.nextLong(1L shl 40, Long.MAX_VALUE).toString(36)
    private val remoteCache = java.util.concurrent.ConcurrentHashMap<String, Int>()


    @Synchronized
    fun start() {
        if (server != null) return
        port = findFreePort()
        // ShontiNuvio: this phone only. Without a host Ktor listened on every network, so anyone on the same Wi-Fi
        // could pull the viewer's Telegram files through the phone. The player uses 127.0.0.1 anyway.
        server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            routing {
                get("/file/{fileId}") {
                    val linkFileId = call.parameters["fileId"]?.toIntOrNull()
                    log.d { "Streaming request: fileId=$linkFileId range=${call.request.headers[HttpHeaders.Range]}" }
                    if (linkFileId == null) {
                        call.respond(HttpStatusCode.BadRequest)
                        return@get
                    }
                    // ShontiNuvio: a link saved in an earlier launch: find the file again by its remote id.
                    val remoteId = call.request.queryParameters["r"]
                    val fileId = if (!remoteId.isNullOrBlank() && call.request.queryParameters["s"] != launchToken) {
                        fileIdForRemote(remoteId) ?: linkFileId
                    } else {
                        linkFileId
                    }

                    val prev = lastStreamedFileId
                    if (prev != null && prev != fileId) {
                        scope.launch { deleteFile(prev) }
                    }
                    lastStreamedFileId = fileId

                    val rangeHeader = call.request.headers[HttpHeaders.Range]
                    val (rangeStart, rangeEnd) = parseRange(rangeHeader)

                    val fileInfo = getFileInfo(fileId)
                    val totalSize = fileInfo?.second ?: 0L
                    val localPath = fileInfo?.first
                    log.d { "FileInfo: fileId=$fileId totalSize=$totalSize localPath=$localPath" }

                    if (totalSize <= 0L) {
                        call.respond(HttpStatusCode.NotFound)
                        return@get
                    }

                    val (start, end) = telegramByteRange(rangeStart, rangeEnd, totalSize) ?: run {
                        call.response.header(HttpHeaders.ContentRange, "bytes */$totalSize")
                        call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
                        return@get
                    }
                    val length = end - start + 1

                    call.response.header(HttpHeaders.ContentLength, length.toString())
                    call.response.header(HttpHeaders.AcceptRanges, "bytes")
                    call.response.header(
                        HttpHeaders.ContentRange,
                        "bytes $start-$end/$totalSize"
                    )

                    val status = if (rangeHeader != null) HttpStatusCode.PartialContent else HttpStatusCode.OK

                    call.respondBytesWriter(
                        contentType = io.ktor.http.ContentType.Video.Any,
                        status = status
                    ) {
                        var offset = start
                        while (offset <= end) {
                            val chunkSize = minOf(CHUNK_SIZE.toLong(), end - offset + 1).toInt()
                            val bytes = downloadChunk(fileId, offset, chunkSize, window = minOf(PREFETCH_SIZE, end - offset + 1))
                            // Hang up: ending normally would leave the player waiting (65 s) for the promised bytes.
                            if (bytes == null || bytes.isEmpty()) throw IOException("Telegram bytes at $offset did not arrive")
                            writeFully(bytes)
                            offset += bytes.size
                        }
                    }
                }
            }
        }
        server!!.start(wait = false)
        log.d { "Streaming proxy started on port $port" }
    }

    fun stop() {
        lastStreamedFileId?.let { scope.launch { deleteFile(it) } }
        lastStreamedFileId = null
        server?.stop(0, 0)
        server = null
        log.d { "Streaming proxy stopped" }
    }

    private suspend fun deleteFile(fileId: Int) {
        runCatching {
            TelegramClient.sendRequest(TdApi.CancelDownloadFile().also { req ->
                req.fileId = fileId
                req.onlyIfPending = false
            })
        }
        runCatching {
            TelegramClient.sendRequest(TdApi.DeleteFile().also { it.fileId = fileId })
            log.d { "Deleted cached file $fileId" }
        }
    }

    /** ShontiNuvio: a local link (maybe from an earlier launch) on the server that runs now. */
    fun refreshUrl(url: String): String {
        if (server == null) start()
        return TelegramLocalUrls.withPort(url, port)
    }

    private suspend fun fileIdForRemote(remoteId: String): Int? {
        remoteCache[remoteId]?.let { return it }
        val file = runCatching {
            TelegramClient.sendRequest(TdApi.GetRemoteFile(remoteId, null)) as? TdApi.File
        }.getOrNull() ?: return null
        return file.id.takeIf { it > 0 }?.also { remoteCache[remoteId] = it }
    }

    fun getUrl(fileId: Int, remoteId: String = ""): String {
        if (server == null) start()
        val url = TelegramLocalUrls.fileUrl(port, fileId, remoteId, launchToken)
        log.d { "Generated stream URL: $url" }
        return url
    }

    /** [window]: how far ahead TDLib may download, never past the range asked for. */
    private suspend fun downloadChunk(
        fileId: Int,
        offset: Long,
        limit: Int,
        window: Long
    ): ByteArray? {
        val turns = fileTurns.of(fileId)
        val download = TdlibDownload(fileId)
        // ShontiNuvio: a parallel range request can trim the file between our poll and our read, and Android may
        // clear the cache folder. Then the read fails: download once more.
        repeat(2) { attempt ->
            if (!turns.awaitReady(download, offset, limit, window)) return null

            val data = try {
                trimLock.withLock {
                    TelegramClient.sendRequest(TdApi.ReadFilePart(fileId, offset, limit.toLong())) as? TdApi.Data
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 1) return null
                log.d { "Read of $fileId@$offset failed (${e.message}), downloading again" }
                null
            }
            data?.data?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }

    private class TdlibDownload(private val fileId: Int) : TelegramFileDownload {
        override suspend fun readyFrom(offset: Long): Long {
            // From our own position: downloadedPrefixSize counts from wherever the last reader moved the download.
            val ready = try {
                (TelegramClient.sendRequest(TdApi.GetFileDownloadedPrefixSize(fileId, offset)) as? TdApi.FileDownloadedPrefixSize)
                    ?.size ?: 0L
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                0L
            }
            if (ready > 0L) return ready
            val file = TelegramClient.sendRequest(TdApi.GetFile(fileId)) as? TdApi.File
            return if (file?.local?.isDownloadingCompleted == true) Long.MAX_VALUE else 0L
        }

        override suspend fun download(offset: Long, window: Long) {
            TelegramClient.sendRequest(TdApi.DownloadFile().also { req ->
                req.fileId = fileId
                req.priority = DOWNLOAD_PRIORITY
                req.offset = offset
                req.limit = window
                req.synchronous = false
            })
        }

        override suspend fun beforeDownload(offset: Long, limit: Int) = trimIfOverCap(fileId, offset, limit)
    }

    /**
     * ShontiNuvio: keeps one streamed video under [DISK_CAP_BYTES]. When TDLib holds more than that and the
     * bytes at [offset] are not on disk yet, the local copy is deleted (the file id stays valid) so the next
     * download starts fresh from the viewer's position.
     */
    private suspend fun trimIfOverCap(fileId: Int, offset: Long, limit: Int) {
        trimLock.withLock {
            val file = runCatching { TelegramClient.sendRequest(TdApi.GetFile(fileId)) as? TdApi.File }.getOrNull()
                ?: return
            val local = file.local ?: return
            if (local.downloadedSize <= DISK_CAP_BYTES) return
            val partReady = runCatching {
                (TelegramClient.sendRequest(TdApi.GetFileDownloadedPrefixSize(fileId, offset)) as? TdApi.FileDownloadedPrefixSize)
                    ?.size ?: 0L
            }.getOrDefault(0L)
            if (partReady >= limit) return
            log.d { "Trimming streamed file $fileId: ${local.downloadedSize / (1024 * 1024)} MB on disk, reading at $offset" }
            deleteFile(fileId)
        }
    }

    private suspend fun getFileInfo(fileId: Int): Pair<String?, Long>? {
        val file = TelegramClient.sendRequest(TdApi.GetFile(fileId)) as? TdApi.File ?: return null
        val totalSize = file.size.takeIf { it > 0 } ?: file.expectedSize
        val localPath = file.local?.path?.takeIf { it.isNotBlank() }
        return Pair(localPath, totalSize)
    }

    private fun parseRange(header: String?): Pair<Long?, Long?> {
        if (header == null) return Pair(null, null)
        return try {
            val range = header.removePrefix("bytes=")
            val parts = range.split("-")
            val start = parts.getOrNull(0)?.toLongOrNull()
            val end = parts.getOrNull(1)?.toLongOrNull()
            Pair(start, end)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Pair(null, null)
        }
    }

    private fun findFreePort(): Int {
        ServerSocket(0).use { return it.localPort }
    }
}
