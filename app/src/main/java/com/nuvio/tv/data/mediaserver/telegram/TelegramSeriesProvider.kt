package com.nuvio.tv.data.mediaserver.telegram

import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.data.mediaserver.ServerCandidate
import com.nuvio.tv.data.mediaserver.ServerCapability
import com.nuvio.tv.data.mediaserver.ServerException
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.ServerItemDetails
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.mediaserver.ServerLibrary
import com.nuvio.tv.data.mediaserver.ServerMediaKind
import com.nuvio.tv.data.mediaserver.ServerPage
import com.nuvio.tv.data.mediaserver.ServerPlayMethod
import com.nuvio.tv.data.mediaserver.ServerPlaybackRequest
import com.nuvio.tv.data.mediaserver.ServerPlaybackSession
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.data.mediaserver.ServerProvider
import com.nuvio.tv.data.mediaserver.ServerSession
import com.nuvio.tv.data.mediaserver.ServerTitle
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.features.telegram.TelegramRepository
import com.nuvio.tv.features.telegram.series.TelegramEpisode
import com.nuvio.tv.features.telegram.series.TelegramEpisodeFile
import com.nuvio.tv.features.telegram.series.TelegramSeriesDef
import com.nuvio.tv.features.telegram.series.TelegramSeriesScanner
import com.nuvio.tv.features.telegram.series.TelegramSeriesStore
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.withTimeoutOrNull
import com.nuvio.tv.shonti.heEn

/**
 * ShontiNuvio: the viewer's Telegram series channels as a media server of the app, so they get a home row,
 * a details page with seasons and episodes, continue watching and the normal player, like a Plex or Jellyfin
 * library. It lives on this device only (the Telegram sign-in is not part of the Nuvio account).
 *
 * Item ids: a series is its [TelegramSeriesDef.id]; an episode is "<series id>/<season>/<episode>".
 * A playable file is "<chat id>_<message id>".
 */
class TelegramSeriesProvider : ServerProvider {
    override val id: String = ID
    override val displayName: String = "Telegram"
    override val capabilities: Set<ServerCapability> = emptySet()
    override val minimumVersion: String = ""
    override val syncsSignIn: Boolean = false

    // Kids profiles get no Telegram row (channel content can't be filtered by age).
    override suspend fun libraries(session: ServerSession): List<ServerLibrary> =
        if (com.nuvio.tv.shonti.ShontiKidsState.active) emptyList() else listOf(ServerLibrary(id = LIBRARY_ID, name = LIBRARY_NAME, kind = ServerMediaKind.SERIES))

    override suspend fun libraryPage(
        session: ServerSession,
        library: ServerLibrary,
        start: Int,
        limit: Int
    ): ServerPage<ServerTitle> {
        if (start == 0) TelegramSeriesScanner.refreshStale()
        val all = TelegramSeriesStore.series()
        val items = all.drop(start).take(limit).map { def -> ServerTitle(preview(session, def)) }
        return ServerPage(items, all.size)
    }

    override suspend fun details(session: ServerSession, itemId: String): ServerItemDetails {
        val def = TelegramSeriesStore.find(seriesIdOf(itemId)) ?: throw ServerException(ServerFailure.NOT_FOUND)
        // Opening a series checks the channel for new episodes, but never waits long for it.
        if (TelegramSeriesScanner.isReady && TelegramSeriesScanner.isStale(def.id)) {
            val scan = TelegramSeriesScanner.refresh(def)
            if (TelegramSeriesStore.index(def.id) == null) withTimeoutOrNull(FIRST_SCAN_WAIT_MS) { scan.await() }
            else withTimeoutOrNull(RESCAN_WAIT_MS) { scan.await() }
        }
        val episodes = TelegramSeriesStore.episodes(def.id)
        val preview = preview(session, def)
        val meta = Meta(
            id = preview.id,
            type = ContentType.SERIES,
            rawType = ServerMediaKind.SERIES.contentType,
            name = def.name,
            poster = preview.poster,
            posterShape = PosterShape.POSTER,
            background = def.background ?: preview.poster,
            logo = null,
            description = description(def),
            releaseInfo = def.year?.toString(),
            imdbRating = null,
            genres = emptyList(),
            runtime = null,
            director = emptyList(),
            cast = emptyList(),
            videos = episodes.map { video(session, def, it) },
            country = null,
            awards = null,
            language = null,
            links = emptyList()
        )
        return ServerItemDetails(meta = meta, externalIds = TrackingExternalIds())
    }

    override suspend fun candidates(session: ServerSession, itemId: String): List<ServerCandidate> {
        val episode = episodeOf(itemId) ?: return emptyList()
        val def = TelegramSeriesStore.find(seriesIdOf(itemId)) ?: return emptyList()
        val ref = ServerItemRef(session.connection.id, itemId)
        return episode.files.map { file ->
            ServerCandidate(
                target = ServerPlaybackTarget(ref, mediaSourceId(def.chatId, file.messageId)),
                title = quality(file),
                description = listOfNotNull(def.chatTitle, size(file.sizeBytes)).joinToString(" • "),
                filename = file.fileName.ifBlank { null },
                sizeBytes = file.sizeBytes.takeIf { it > 0 }
            )
        }
    }

    override suspend fun preparePlayback(session: ServerSession, request: ServerPlaybackRequest): ServerPlaybackSession {
        if (!TelegramSeriesScanner.isReady) throw ServerException(ServerFailure.UNREACHABLE, "Telegram is not connected")
        val itemId = request.target.item.itemId
        val source = request.target.mediaSourceId ?: run {
            val def = TelegramSeriesStore.find(seriesIdOf(itemId)) ?: throw ServerException(ServerFailure.NOT_FOUND)
            val file = episodeOf(itemId)?.files?.firstOrNull() ?: throw ServerException(ServerFailure.NOT_FOUND)
            mediaSourceId(def.chatId, file.messageId)
        }
        val (chatId, messageId) = parseMediaSource(source) ?: throw ServerException(ServerFailure.NOT_FOUND)
        val fileId = TelegramSeriesScanner.fileId(chatId, messageId)
            ?: throw ServerException(ServerFailure.NOT_FOUND, "The Telegram post is gone")
        return ServerPlaybackSession(
            target = ServerPlaybackTarget(request.target.item, source),
            mediaSourceId = source,
            url = TelegramRepository.getStreamUrl(fileId),
            headers = emptyMap(),
            subtitles = emptyList(),
            playSessionId = null,
            playMethod = ServerPlayMethod.DIRECT_PLAY
        )
    }

    private fun preview(session: ServerSession, def: TelegramSeriesDef): MetaPreview {
        val poster = def.poster ?: TelegramSeriesStore.posterFile(def.id)?.takeIf { it.exists() }?.let { "file://${it.absolutePath}" }
        return MetaPreview(
            id = ServerItemRef(session.connection.id, def.id).encode(),
            type = ContentType.SERIES,
            rawType = ServerMediaKind.SERIES.contentType,
            name = def.name,
            poster = poster,
            posterShape = PosterShape.POSTER,
            background = def.background,
            logo = null,
            description = description(def),
            releaseInfo = def.year?.toString(),
            imdbRating = null,
            genres = emptyList()
        )
    }

    private fun description(def: TelegramSeriesDef): String {
        val source = heEn("מטלגרם: ${def.chatTitle}", "From Telegram: ${def.chatTitle}")
        return listOfNotNull(def.overview, source).joinToString("\n\n")
    }

    private fun video(session: ServerSession, def: TelegramSeriesDef, episode: TelegramEpisode): Video {
        val newest = episode.files.maxByOrNull { it.date }
        return Video(
            id = ServerItemRef(session.connection.id, "${def.id}/${episode.key}").encode(),
            title = episode.title,
            released = newest?.date?.let { Instant.ofEpochSecond(it.toLong()).atOffset(ZoneOffset.UTC).toLocalDate().toString() },
            thumbnail = null,
            season = episode.season,
            episode = episode.episode,
            overview = newest?.caption?.takeIf { it.isNotBlank() }?.take(300),
            runtime = episode.files.firstOrNull { it.durationSec > 0 }?.durationSec?.div(60)?.takeIf { it > 0 },
            available = true
        )
    }

    private fun episodeOf(itemId: String): TelegramEpisode? {
        val parts = itemId.split('/')
        if (parts.size != 3) return null
        val season = parts[1].toIntOrNull() ?: return null
        val number = parts[2].toIntOrNull() ?: return null
        return TelegramSeriesStore.episodes(parts[0]).firstOrNull { it.season == season && it.episode == number }
    }

    private fun quality(file: TelegramEpisodeFile): String {
        val text = "${file.fileName} ${file.caption}".lowercase()
        return when {
            "2160" in text || "4k" in text -> "Telegram 4K"
            "1080" in text -> "Telegram 1080p"
            "720" in text -> "Telegram 720p"
            "480" in text -> "Telegram 480p"
            else -> "Telegram"
        }
    }

    private fun size(bytes: Long): String? = when {
        bytes <= 0 -> null
        bytes >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
        else -> "${bytes / (1024 * 1024)} MB"
    }

    companion object {
        const val ID = "telegram"
        const val LIBRARY_ID = "series"
        val LIBRARY_NAME: String get() = com.nuvio.tv.shonti.heEn("ערוצי סדרות", "Series channels")
        const val CONNECTION_NAME = "טלגרם"
        /** The row prefix in the app language (the saved connection keeps the Hebrew name). */
        val connectionDisplayName: String get() = com.nuvio.tv.shonti.heEn("טלגרם", "Telegram")
        private const val FIRST_SCAN_WAIT_MS = 25_000L
        private const val RESCAN_WAIT_MS = 4_000L

        fun seriesIdOf(itemId: String): String = itemId.substringBefore('/')

        fun mediaSourceId(chatId: Long, messageId: Long): String = "${chatId}_$messageId"

        fun parseMediaSource(value: String): Pair<Long, Long>? {
            val chat = value.substringBeforeLast('_', "").toLongOrNull() ?: return null
            val message = value.substringAfterLast('_').toLongOrNull() ?: return null
            return chat to message
        }
    }
}
