package com.nuvio.tv.features.telegram

import android.util.Log
import com.nuvio.tv.features.telegram.live.TelegramLiveAccess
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
import java.net.ServerSocket

object TelegramStreamingProxy {
    private const val TAG = "Telegram"
    private const val CHUNK_SIZE = 2 * 1024 * 1024
    private const val PREFETCH_SIZE = 20 * 1024 * 1024L
    private const val DOWNLOAD_TIMEOUT_MS = 30_000L
    private const val DOWNLOAD_PRIORITY = 32
    private const val POLL_INTERVAL_MS = 100L
    /**
     * ShontiNuvio: most disk one streamed video may hold. TDLib keeps every part it downloaded until the file
     * is deleted, so a long movie with seeks could fill a TV with little storage. Past this size the parts
     * already played are dropped and the download goes on from where the viewer is now.
     */
    private const val DISK_CAP_BYTES = 100L * 1024 * 1024
    /** ShontiNuvio: smaller cap when the device is nearly full (idea from ARVIO). */
    private const val LOW_STORAGE_DISK_CAP_BYTES = 32L * 1024 * 1024
    private const val LOW_STORAGE_THRESHOLD_BYTES = 500L * 1024 * 1024
    /** Guards trims and reads: a trim never deletes bytes while another range request reads them. */
    private val trimLock = Mutex()
    /** One per streamed file: playback and the seek-bar thumbnails take turns on its download. */
    private val downloadTurns = java.util.concurrent.ConcurrentHashMap<Int, TelegramDownloadTurns>()

    internal fun diskCapBytes(freeSpace: Long): Long =
        if (freeSpace < LOW_STORAGE_THRESHOLD_BYTES) LOW_STORAGE_DISK_CAP_BYTES else DISK_CAP_BYTES

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var port: Int = 0
    private var server: io.ktor.server.engine.EmbeddedServer<*, *>? = null
    @Volatile private var lastStreamedFileId: Int? = null
    private val access = TelegramFileAccess(TelegramLiveAccess.newKey())


    @Synchronized
    fun start() {
        if (server != null) return
        port = findFreePort()
        // ShontiNuvio: this device only. Without a host Ktor listened on every network, so anyone on the home
        // network could pull the viewer's Telegram files through the TV. Players on the TV use 127.0.0.1 anyway.
        server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            routing {
                get(TelegramFileAccess.ROUTE) {
                    // First of all: a request for another file also drops the one that is playing.
                    if (!access.allows(call.parameters[TelegramFileAccess.KEY])) {
                        call.respond(HttpStatusCode.Forbidden)
                        return@get
                    }
                    val fileId = call.parameters[TelegramFileAccess.FILE_ID]?.toIntOrNull()
                    Log.d(TAG, "Streaming request: fileId=$fileId range=${call.request.headers[HttpHeaders.Range]}")
                    if (fileId == null) {
                        call.respond(HttpStatusCode.BadRequest)
                        return@get
                    }

                    TelegramRepository.ensureFilesDirsIfKnown()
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
                    Log.d("Telegram", "FileInfo: fileId=$fileId totalSize=$totalSize localPath=$localPath" )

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
                            if (bytes == null || bytes.isEmpty()) break
                            writeFully(bytes)
                            offset += bytes.size
                        }
                    }
                }
            }
        }
        server!!.start(wait = false)
        Log.d("Telegram", "Streaming proxy started on port $port" )
    }

    fun stop() {
        lastStreamedFileId?.let { scope.launch { deleteFile(it) } }
        lastStreamedFileId = null
        server?.stop(0, 0)
        server = null
        Log.d("Telegram", "Streaming proxy stopped" )
    }

    /** ShontiNuvio: tells TDLib to forget the last streamed video, before its files are cleared. */
    fun dropLastStreamed() {
        val last = lastStreamedFileId ?: return
        lastStreamedFileId = null
        scope.launch { deleteFile(last) }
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
            Log.d("Telegram", "Deleted cached file $fileId" )
        }
    }

    fun getUrl(fileId: Int): String {
        if (server == null) start()
        return "http://127.0.0.1:$port${access.path(fileId)}"
    }

    /** [window]: how far ahead TDLib may download, never past the range asked for (thumbnails read small ranges). */
    private suspend fun downloadChunk(
        fileId: Int,
        offset: Long,
        limit: Int,
        window: Long
    ): ByteArray? {
        val turns = downloadTurns.getOrPut(fileId) { TelegramDownloadTurns(POLL_INTERVAL_MS, DOWNLOAD_TIMEOUT_MS) }
        val download = TdlibDownload(fileId)
        // ShontiNuvio: a parallel range request (the player reads the index at the end of MKV/MP4 files) can trim
        // the file between our poll and our read. Then the read comes back empty or fails: download once more.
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
                Log.d(TAG, "Read of $fileId@$offset failed (${e.message}), downloading again")
                null
            }
            data?.data?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }

    private class TdlibDownload(private val fileId: Int) : TelegramFileDownload {
        override suspend fun readyFrom(offset: Long): Long {
            val ready = try {
                (TelegramClient.sendRequest(TdApi.GetFileDownloadedPrefixSize(fileId, offset)) as? TdApi.FileDownloadedPrefixSize)
                    ?.size ?: 0L
            } catch (e: TelegramApiException) {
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
     * ShontiNuvio: keeps one streamed video under [DISK_CAP_BYTES] (32 MB when the device is nearly full). When TDLib holds more than that and the
     * bytes at [offset] are not on disk yet, the local copy is deleted (the file id stays valid) so the next
     * download starts fresh from the viewer's position. Data that is already there is never thrown away
     * right before it is read.
     */
    private suspend fun trimIfOverCap(fileId: Int, offset: Long, limit: Int) {
        trimLock.withLock {
            val file = runCatching { TelegramClient.sendRequest(TdApi.GetFile(fileId)) as? TdApi.File }.getOrNull()
                ?: return
            val local = file.local ?: return
            val freeSpace = local.path.takeIf { it.isNotEmpty() }
                ?.let { runCatching { java.io.File(it).parentFile?.usableSpace }.getOrNull() }
                ?: Long.MAX_VALUE
            if (local.downloadedSize <= diskCapBytes(freeSpace)) return
            val partReady = runCatching {
                (TelegramClient.sendRequest(TdApi.GetFileDownloadedPrefixSize(fileId, offset)) as? TdApi.FileDownloadedPrefixSize)
                    ?.size ?: 0L
            }.getOrDefault(0L)
            if (partReady >= limit) return
            Log.d(TAG, "Trimming streamed file $fileId: ${local.downloadedSize / (1024 * 1024)} MB on disk, reading at $offset")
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
