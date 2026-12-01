package com.nuvio.tv.features.telegram.series

import android.util.Log
import com.nuvio.tv.features.telegram.TelegramClient
import com.nuvio.tv.features.telegram.TelegramRepository
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import org.drinkless.tdlib.TdApi

/**
 * ShontiNuvio: reads the viewer's channels through their own Telegram account (TDLib) and finds the video posts
 * of each series. A whole channel is one series; a custom series keeps only the posts that name its keywords.
 * Scans run in the background and later ones only read posts newer than the last scan.
 */
object TelegramSeriesScanner {
    private const val TAG = "TelegramSeries"
    private const val PAGE = 100
    private const val MAX_MESSAGES_PER_FILTER = 4000
    private const val REQUEST_TIMEOUT_MS = 20_000L
    const val STALE_MS = 20 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<String, Deferred<TelegramSeriesIndex?>>()

    val isReady: Boolean get() = TelegramRepository.isAuthenticated()

    /** The viewer's channels and groups, most recent first (main list, then archived). */
    suspend fun channels(): List<TelegramChannel> {
        if (!isReady) return emptyList()
        val lists = listOf<TdApi.ChatList>(TdApi.ChatListMain(), TdApi.ChatListArchive())
        val ids = LinkedHashSet<Long>()
        for (list in lists) {
            request(TdApi.LoadChats(list, 300))
            (request(TdApi.GetChats(list, 500)) as? TdApi.Chats)?.chatIds?.forEach { ids += it }
        }
        return ids.mapNotNull { id ->
            val chat = request(TdApi.GetChat(id)) as? TdApi.Chat ?: return@mapNotNull null
            when (val type = chat.type) {
                is TdApi.ChatTypeSupergroup -> TelegramChannel(chat.id, chat.title, type.isChannel)
                is TdApi.ChatTypeBasicGroup -> TelegramChannel(chat.id, chat.title, false)
                else -> null
            }
        }
    }

    /** Scans [def] right now without saving: the "check / preview" step before a series is saved. */
    suspend fun preview(def: TelegramSeriesDef): TelegramSeriesIndex = scan(def, previous = null)

    /** Starts (or joins) a scan of [def]; [full] reads the whole channel again instead of only new posts. */
    fun refresh(def: TelegramSeriesDef, full: Boolean = false): Deferred<TelegramSeriesIndex?> {
        running[def.id]?.takeIf { it.isActive }?.let { return it }
        val job = scope.async {
            try {
                val previous = if (full) null else TelegramSeriesStore.index(def.id)
                scan(def, previous).also { TelegramSeriesStore.saveIndex(it) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Scan of ${def.name} failed", e)
                null
            } finally {
                running.remove(def.id)
            }
        }
        running[def.id] = job
        return job
    }

    fun isStale(seriesId: String): Boolean {
        val scannedAt = TelegramSeriesStore.index(seriesId)?.scannedAtMs ?: 0L
        return System.currentTimeMillis() - scannedAt > STALE_MS
    }

    /** Keeps every series fresh: called when the Telegram row is shown. */
    fun refreshStale() {
        if (!isReady) return
        TelegramSeriesStore.series().filter { isStale(it.id) }.forEach { refresh(it) }
    }

    fun isScanning(seriesId: String): Boolean = running[seriesId]?.isActive == true

    private suspend fun scan(def: TelegramSeriesDef, previous: TelegramSeriesIndex?): TelegramSeriesIndex {
        if (!isReady) throw IllegalStateException("Telegram is not connected")
        ensureChat(def.chatId)
        val stopAt = previous?.newestMessageId ?: 0L
        val found = LinkedHashMap<Long, TelegramEpisodeFile>()
        val filters = listOf<TdApi.SearchMessagesFilter>(TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterDocument())
        for (filter in filters) {
            var from = 0L
            var read = 0
            while (read < MAX_MESSAGES_PER_FILTER) {
                val page = request(TdApi.SearchChatMessages().also { req ->
                    req.chatId = def.chatId
                    req.query = ""
                    req.fromMessageId = from
                    req.offset = 0
                    req.limit = PAGE
                    req.filter = filter
                }) as? TdApi.FoundChatMessages ?: break
                if (page.messages.isEmpty()) break
                var reachedKnown = false
                for (message in page.messages) {
                    if (message.id <= stopAt) {
                        reachedKnown = true
                        break
                    }
                    val file = episodeFile(message) ?: continue
                    if (TelegramEpisodeParser.matchesKeywords(file.fileName, file.caption, def.keywords)) found[message.id] = file
                }
                read += page.messages.size
                if (reachedKnown || page.nextFromMessageId == 0L) break
                from = page.nextFromMessageId
            }
        }
        val kept = previous?.files.orEmpty().filterNot { it.messageId in found }
        val files = (kept + found.values).sortedBy { it.date }
        return TelegramSeriesIndex(
            seriesId = def.id,
            files = files,
            newestMessageId = maxOf(stopAt, files.maxOfOrNull { it.messageId } ?: 0L),
            scannedAtMs = System.currentTimeMillis()
        )
    }

    private fun episodeFile(message: TdApi.Message): TelegramEpisodeFile? {
        val file = when (val content = message.content) {
            is TdApi.MessageVideo -> TelegramEpisodeFile(
                messageId = message.id,
                date = message.date,
                fileName = content.video.fileName.orEmpty(),
                caption = content.caption?.text.orEmpty(),
                sizeBytes = content.video.video.size,
                durationSec = content.video.duration
            )
            is TdApi.MessageDocument -> {
                val document = content.document
                val name = document.fileName.orEmpty()
                val video = document.mimeType.orEmpty().startsWith("video/") ||
                    document.mimeType == "application/x-matroska" ||
                    VIDEO_EXTENSION.containsMatchIn(name)
                if (!video) return null
                TelegramEpisodeFile(
                    messageId = message.id,
                    date = message.date,
                    fileName = name,
                    caption = content.caption?.text.orEmpty(),
                    sizeBytes = document.document.size
                )
            }
            else -> return null
        }
        // Trailers and clips are not episodes.
        if (file.durationSec in 1..299 || (file.sizeBytes in 1..MIN_EPISODE_BYTES && file.durationSec == 0)) return null
        val parsed = TelegramEpisodeParser.parse(file.fileName, file.caption)
        return file.copy(season = parsed.season, episode = parsed.episode, part = parsed.part)
    }

    /** The TDLib file id behind a post, for the streaming proxy. File ids only live for this session, so it is read each time. */
    suspend fun fileId(chatId: Long, messageId: Long): Int? {
        if (!isReady) return null
        ensureChat(chatId)
        val message = request(TdApi.GetMessage(chatId, messageId)) as? TdApi.Message ?: return null
        return when (val content = message.content) {
            is TdApi.MessageVideo -> content.video.video.id
            is TdApi.MessageDocument -> content.document.document.id
            else -> null
        }
    }

    /** Copies the channel's photo to [target], the poster when TMDB has nothing for the series. */
    suspend fun saveChatPhoto(chatId: Long, target: File): Boolean {
        if (!isReady) return false
        ensureChat(chatId)
        val chat = request(TdApi.GetChat(chatId)) as? TdApi.Chat ?: return false
        val photo = chat.photo?.big ?: chat.photo?.small ?: return false
        val downloaded = request(TdApi.DownloadFile().also { req ->
            req.fileId = photo.id
            req.priority = 1
            req.offset = 0
            req.limit = 0
            req.synchronous = true
        }) as? TdApi.File ?: return false
        val path = downloaded.local?.path?.takeIf { it.isNotBlank() && downloaded.local.isDownloadingCompleted } ?: return false
        return runCatching { File(path).copyTo(target, overwrite = true); true }.getOrDefault(false)
    }

    /** TDLib keeps no chat database here, so after a restart a chat is unknown until the chat list is loaded. */
    private suspend fun ensureChat(chatId: Long) {
        if (request(TdApi.GetChat(chatId)) is TdApi.Chat) return
        for (list in listOf<TdApi.ChatList>(TdApi.ChatListMain(), TdApi.ChatListArchive())) {
            request(TdApi.LoadChats(list, 300))
            request(TdApi.GetChats(list, 500))
            if (request(TdApi.GetChat(chatId)) is TdApi.Chat) return
        }
    }

    private suspend fun request(function: TdApi.Function<out TdApi.Object>): TdApi.Object? =
        try {
            TelegramClient.sendRequest(function, REQUEST_TIMEOUT_MS)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }

    private val VIDEO_EXTENSION = Regex("""\.(mkv|mp4|avi|mov|m4v|ts|webm)$""", RegexOption.IGNORE_CASE)
    private const val MIN_EPISODE_BYTES = 40L * 1024 * 1024
}
