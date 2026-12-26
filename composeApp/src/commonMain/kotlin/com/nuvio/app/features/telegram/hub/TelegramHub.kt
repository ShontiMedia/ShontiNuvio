package com.nuvio.app.features.telegram.hub

import co.touchlab.kermit.Logger
import com.nuvio.app.features.telegram.live.TelegramLive
import com.nuvio.app.features.telegram.live.TelegramLivePlatform
import com.nuvio.app.shonti.ShontiStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import com.nuvio.app.shonti.heEn

/**
 * ShontiNuvio (phone port of the TV app's Telegram screen): what the Telegram screen reads from the viewer's own
 * account. Their channels and groups (with unread counts), the videos of one channel, a search of video posts
 * across all their chats, and "my series": channels the viewer marked as a series, sorted into seasons and
 * episodes from the posts' names. Live broadcasts come from [TelegramLive].
 */
object TelegramHub {
    private val log = Logger.withTag("TelegramHub")
    private const val KEY_SERIES = "tghub_series"
    private const val PAGE = 100
    /** How many video posts a series reads from its channel (newest first). */
    private const val SERIES_MAX_FILES = 600
    const val NEW_EPISODE_SECONDS = 3L * 24 * 3600

    data class HubChannel(
        val chatId: Long,
        val title: String,
        val isChannel: Boolean,
        val unread: Int,
        val lastMessageDate: Int,
    )

    data class HubVideo(
        val chatId: Long,
        val chatTitle: String,
        val messageId: Long,
        val title: String,
        val fileName: String,
        val caption: String,
        val date: Int,
        val sizeBytes: Long,
        val durationSec: Int,
        val fileId: Int,
        val remoteId: String,
    )

    /** A channel the viewer keeps as a series. [keywords] (optional) keeps only posts naming one of them. */
    @Serializable
    data class HubSeries(
        val chatId: Long,
        val name: String,
        val keywords: List<String> = emptyList(),
        // From the TV app through TelegramSeriesCloud (artwork it found); empty for series made on this phone.
        val chatTitle: String? = null,
        val tmdbId: Int? = null,
        val poster: String? = null,
        val background: String? = null,
        val overview: String? = null,
        val year: Int? = null,
        val createdAtMs: Long = 0,
    ) {
        val id: String get() = "$chatId:${keywords.joinToString(",")}"
    }

    data class HubEpisode(val season: Int, val episode: Int, val label: String, val files: List<HubVideo>) {
        val newest: Int get() = files.maxOfOrNull { it.date } ?: 0
    }

    private val json = Json { ignoreUnknownKeys = true }

    val isSupported: Boolean get() = TelegramLive.isSupported

    /** Signed in now, or a saved session that signs in by itself. */
    fun isConnected(): Boolean = isSupported &&
        runCatching { TelegramLivePlatform.isSignedIn() || TelegramLivePlatform.hasSession() }.getOrDefault(false)

    val signedIn: Flow<Boolean> get() = TelegramLivePlatform.signedIn

    fun isSignedIn(): Boolean = runCatching { TelegramLivePlatform.isSignedIn() }.getOrDefault(false)

    // ---- Opening the screen from anywhere (Live TV header, Shonti page) ----

    private val openRequestsFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** The app's navigation listens and opens the Telegram screen. */
    val openRequests: SharedFlow<Unit> = openRequestsFlow.asSharedFlow()

    fun requestOpen() {
        openRequestsFlow.tryEmit(Unit)
    }

    /** A series the Telegram screen opens right away (tapped on the Home row); taken once by the screen. */
    private val pendingSeriesFlow = MutableStateFlow<HubSeries?>(null)

    fun requestOpenSeries(series: HubSeries) {
        pendingSeriesFlow.value = series
        requestOpen()
    }

    fun takePendingSeries(): HubSeries? = pendingSeriesFlow.value.also { pendingSeriesFlow.value = null }

    // ---- Channels and videos ----

    /** The viewer's channels and groups (main list, then archived), the ones with new posts first. */
    suspend fun channels(): List<HubChannel> {
        if (!isSignedIn()) return emptyList()
        val ids = LinkedHashSet<Long>()
        ids += TelegramLivePlatform.chatIds(archive = false, limit = 500).orEmpty()
        ids += TelegramLivePlatform.chatIds(archive = true, limit = 500).orEmpty()
        return ids.mapNotNull { id ->
            val chat = TelegramHubPlatform.chat(id)?.takeIf { it.isGroupOrChannel } ?: return@mapNotNull null
            HubChannel(chat.id, chat.title, chat.isChannel, chat.unread, chat.lastMessageDate)
        }.sortedWith(compareByDescending<HubChannel> { it.unread > 0 }.thenByDescending { it.lastMessageDate })
    }

    /** The newest video posts of [chatId] (videos and video files), newest first. */
    suspend fun channelVideos(chatId: Long, chatTitle: String, limit: Int = PAGE): List<HubVideo> {
        if (!isSignedIn()) return emptyList()
        ensureChat(chatId)
        val found = LinkedHashMap<Long, HubVideo>()
        for (videoFilter in listOf(true, false)) {
            var from = 0L
            var read = 0
            while (read < limit) {
                val page = try {
                    TelegramHubPlatform.chatVideos(chatId, chatTitle, videoFilter, from, minOf(PAGE, limit - read))
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    log.w { "Channel videos failed: ${e.message}" }
                    break
                }
                page.videos.forEach { found[it.messageId] = it }
                read += page.read
                if (page.nextFromMessageId == 0L || page.read == 0) break
                from = page.nextFromMessageId
            }
        }
        return found.values.sortedByDescending { it.date }.take(limit)
    }

    /** Video posts across all of the viewer's chats that match [query]. */
    suspend fun search(query: String): List<HubVideo> {
        if (!isSignedIn() || query.isBlank()) return emptyList()
        return try {
            TelegramHubPlatform.search(query.trim(), 60)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            log.w { "Search failed: ${e.message}" }
            emptyList()
        }
    }

    /** The local link the player plays [video] from. */
    fun streamUrl(video: HubVideo): String = TelegramHubPlatform.streamUrl(video.fileId, video.remoteId)

    /** TDLib may not know a chat after a restart until the chat lists are loaded. */
    private suspend fun ensureChat(chatId: Long) {
        if (TelegramHubPlatform.chat(chatId) != null) return
        for (archive in listOf(false, true)) {
            TelegramLivePlatform.chatIds(archive = archive, limit = 500).orEmpty()
            if (TelegramHubPlatform.chat(chatId) != null) return
        }
    }

    // ---- My series ----

    private val seriesRevisionFlow = MutableStateFlow(0)
    val seriesRevision: StateFlow<Int> = seriesRevisionFlow.asStateFlow()

    fun series(): List<HubSeries> = runCatching {
        json.decodeFromString(ListSerializer(HubSeries.serializer()), ShontiStorage.getString(KEY_SERIES).orEmpty().ifBlank { "[]" })
    }.getOrDefault(emptyList())

    /** Saves [series]; one made here is also sent to the viewer's other devices (TelegramSeriesCloud). */
    fun addSeries(series: HubSeries, fromCloud: Boolean = false) {
        val saved = if (series.createdAtMs > 0) series else series.copy(createdAtMs = Clock.System.now().toEpochMilliseconds())
        val next = series().filterNot { it.id == saved.id } + saved
        saveSeries(next)
        if (!fromCloud) TelegramSeriesCloud.pushUpsert(saved)
    }

    fun removeSeries(series: HubSeries, fromCloud: Boolean = false) {
        saveSeries(series().filterNot { it.id == series.id })
        episodesCache.remove(series.id)
        if (!fromCloud) TelegramSeriesCloud.pushDelete(series)
    }

    /** True when this Telegram account is in [chatId] (a series from another device is only added then). */
    suspend fun canOpenChat(chatId: Long): Boolean {
        if (!isSignedIn()) return false
        ensureChat(chatId)
        return TelegramHubPlatform.chat(chatId) != null
    }

    fun isSeries(chatId: Long): Boolean = series().any { it.chatId == chatId }

    /** Telegram was disconnected: the series came from that account. */
    fun clear() {
        saveSeries(emptyList())
        episodesCache.clear()
    }

    private fun saveSeries(list: List<HubSeries>) {
        ShontiStorage.putString(KEY_SERIES, if (list.isEmpty()) null else json.encodeToString(ListSerializer(HubSeries.serializer()), list))
        seriesRevisionFlow.value++
    }

    private class CachedEpisodes(val at: Long, val episodes: List<HubEpisode>)
    private val episodesCache = HashMap<String, CachedEpisodes>()
    private val episodesLock = Mutex()

    fun cachedEpisodes(series: HubSeries): List<HubEpisode>? = episodesCache[series.id]?.episodes

    /** The series' episodes from its channel, sorted into seasons; kept for 10 minutes unless [refresh]. */
    suspend fun episodes(series: HubSeries, refresh: Boolean = false): List<HubEpisode> = episodesLock.withLock {
        val now = Clock.System.now().toEpochMilliseconds()
        episodesCache[series.id]?.takeIf { !refresh && now - it.at < 10 * 60_000L }?.let { return@withLock it.episodes }
        val files = channelVideos(series.chatId, series.name, SERIES_MAX_FILES)
            .filter { TelegramEpisodeParser.matchesKeywords(it.fileName, it.caption, series.keywords) }
        val episodes = TelegramEpisodeParser.episodes(files)
        episodesCache[series.id] = CachedEpisodes(now, episodes)
        episodes
    }

    fun nowSeconds(): Long = Clock.System.now().epochSeconds

    // ---- Shared helpers ----

    /** The caption's first line when it has one, else the file name without its extension. */
    internal fun titleOf(fileName: String, caption: String): String {
        val line = caption.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        if (line != null) return line.take(90)
        return fileName.substringBeforeLast('.').replace('.', ' ').replace('_', ' ').trim().ifEmpty { heEn("וידאו", "Video") }
    }

    private val VIDEO_EXTENSION = Regex("""\.(mkv|mp4|avi|mov|m4v|ts|webm)$""", RegexOption.IGNORE_CASE)

    /** A document post is a video when its type or its file name says so. */
    internal fun isVideoDocument(mimeType: String, fileName: String): Boolean =
        mimeType.startsWith("video/") || mimeType == "application/x-matroska" || VIDEO_EXTENSION.containsMatchIn(fileName)
}

/** Reads season / episode / part from a post's file name and caption (port of the TV app's parser). */
internal object TelegramEpisodeParser {
    data class Parsed(val season: Int?, val episode: Int?, val part: Int?)

    private const val SEP = """[\s._\-x+,&:]{0,2}"""
    private const val SEP_MID = """[\s._\-x+,&:]{0,4}"""

    private val SEASON_EPISODE = Regex(
        """(?<![a-z])s(?:eason)?$SEP(\d{1,2})${SEP_MID}e(?:p(?:isode)?)?$SEP(\d{1,4})(?!\d)""" +
            """|ע(?:ונה)?$SEP(\d{1,2})${SEP_MID}פ(?:רק)?$SEP(\d{1,4})(?!\d)""",
        RegexOption.IGNORE_CASE,
    )
    private val CROSS = Regex("""(?<![\dx])(\d{1,2})x(\d{2,3})(?![\dp])""", RegexOption.IGNORE_CASE)
    private val SEASON_ONLY = Regex(
        """עונה[\s._\-:]{0,3}(\d{1,2})(?!\d)|(?<![a-z])season[\s._\-:]{0,3}(\d{1,2})(?!\d)|(?<![a-z\d])s(\d{1,2})(?![\de])""",
        RegexOption.IGNORE_CASE,
    )
    private val EPISODE_ONLY = Regex(
        """פרק[\s._\-:#]{0,3}(\d{1,4})(?!\d)|(?<![א-ת])פ(\d{1,4})(?!\d)|(?<![a-z])(?:episode|ep|e|b[öo]l[üu]m)[\s._\-:#]{0,3}(\d{1,4})(?![\dp])""",
        RegexOption.IGNORE_CASE,
    )
    private val PART = Regex("""(?:חלק|part|pt)[\s._\-:#]{0,3}(\d{1,2})(?!\d)""", RegexOption.IGNORE_CASE)
    private val EXTENSION = Regex("""\.(mkv|mp4|avi|mov|wmv|m4v|ts|m2ts|webm)$""", RegexOption.IGNORE_CASE)
    private val NOISE_NUMBERS = Regex(
        """(?<!\d)(?:19|20)\d{2}(?!\d)|\d{3,4}p|[xh]\.?26[45]|\d+(?:\.\d+)?\s?(?:gb|mb)|\d{3,4}x\d{3,4}|5\.1|7\.1|2\.0|aac\d?""",
        RegexOption.IGNORE_CASE,
    )
    private val LONE_NUMBER = Regex("""(?<![\d.])(\d{1,3})(?![\d.])""")
    private val NIQQUD = Regex("""[֑-ׇ]""")
    private val PUNCTUATION = Regex("""[._\-\[\]()'"״׳,!?:|/\\]""")
    private val SPACES = Regex("""\s+""")

    fun parse(fileName: String, caption: String): Parsed {
        val name = fileName.replace(EXTENSION, "")
        val sources = listOf(name, caption).filter { it.isNotBlank() }
        val part = sources.firstNotNullOfOrNull { PART.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        for (text in sources) {
            SEASON_EPISODE.find(text)?.let { m ->
                val s = m.groupValues[1].toIntOrNull() ?: m.groupValues[3].toIntOrNull()
                val e = m.groupValues[2].toIntOrNull() ?: m.groupValues[4].toIntOrNull()
                if (s != null && e != null) return Parsed(s, e, part)
            }
            CROSS.find(text)?.let { m ->
                val s = m.groupValues[1].toInt()
                val e = m.groupValues[2].toInt()
                if (s in 1..40) return Parsed(s, e, part)
            }
        }
        val season = sources.firstNotNullOfOrNull { text ->
            SEASON_ONLY.find(text)?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toIntOrNull() }
        }
        val episode = sources.firstNotNullOfOrNull { text ->
            EPISODE_ONLY.find(text.replace(PART, " "))?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toIntOrNull() }
        } ?: loneNumber(name)
        return Parsed(season, episode, part)
    }

    /** "Show Name 07 720p" / "Show - 12": the only plain number left once years, quality and sizes are gone. */
    private fun loneNumber(name: String): Int? {
        val cleaned = name.replace(NOISE_NUMBERS, " ").replace(PART, " ").replace(SEASON_ONLY, " ")
        val numbers = LONE_NUMBER.findAll(cleaned).map { it.groupValues[1].toInt() }.filter { it in 1..999 }.toList()
        return numbers.singleOrNull()
    }

    fun normalize(text: String): String =
        text.lowercase().replace(NIQQUD, "").replace(PUNCTUATION, " ").replace(SPACES, " ").trim()

    /** True when a post names one of [keywords] (whole words, Hebrew or English, case and punctuation ignored). */
    fun matchesKeywords(fileName: String, caption: String, keywords: List<String>): Boolean {
        val wanted = keywords.map(::normalize).filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return true
        val text = " ${normalize("$fileName $caption")} "
        return wanted.any { keyword ->
            text.contains(" $keyword ") || text.contains(" ה$keyword ") || text.contains(" ו$keyword ")
        }
    }

    /**
     * Sorts files into episodes. Files with the same season/episode/part are versions of one episode.
     * Split episodes (part 1 / part 2) become their own episodes and that season is renumbered in order.
     * Files with no number at all follow the numbered ones, by upload date.
     */
    fun episodes(videos: List<TelegramHub.HubVideo>): List<TelegramHub.HubEpisode> {
        if (videos.isEmpty()) return emptyList()
        data class F(val video: TelegramHub.HubVideo, val parsed: Parsed)
        val files = videos.map { F(it, parse(it.fileName, it.caption)) }
        val result = mutableListOf<TelegramHub.HubEpisode>()
        for ((season, seasonFiles) in files.groupBy { it.parsed.season ?: 1 }.entries.sortedBy { it.key }) {
            val numbered = seasonFiles.filter { it.parsed.episode != null }
            val unnumbered = seasonFiles.filter { it.parsed.episode == null }.sortedBy { it.video.date }
            val groups = numbered
                .groupBy { (it.parsed.episode ?: 0) to (it.parsed.part ?: 0) }
                .entries
                .sortedWith(compareBy<Map.Entry<Pair<Int, Int>, List<F>>> { it.key.first }.thenBy { it.key.second })
            val hasParts = numbered.any { it.parsed.part != null }
            var next = 1
            for ((key, group) in groups) {
                val number = if (hasParts) next else key.first
                val label = if (key.second > 0) heEn("פרק ${key.first} (חלק ${key.second})", "Episode ${key.first} (part ${key.second})") else heEn("פרק ${key.first}", "Episode ${key.first}")
                result += TelegramHub.HubEpisode(season, number, label, group.map { it.video }.sortedByDescending { it.sizeBytes })
                next = number + 1
            }
            var extra = (result.filter { it.season == season }.maxOfOrNull { it.episode } ?: 0) + 1
            for (file in unnumbered) {
                val label = file.video.caption.lineSequence().firstOrNull()?.trim()?.take(80)?.ifBlank { null } ?: heEn("פרק $extra", "Episode $extra")
                result += TelegramHub.HubEpisode(season, extra, label, listOf(file.video))
                extra++
            }
        }
        return result
    }
}
