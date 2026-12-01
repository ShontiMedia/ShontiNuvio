package com.nuvio.tv.features.telegram.series

import kotlinx.serialization.Serializable

/**
 * ShontiNuvio: a series the viewer built from one of their own Telegram channels.
 * Whole channel when [keywords] is empty, otherwise only the posts that name one of the keywords
 * ("Custom series": one channel that uploads several shows).
 */
@Serializable
data class TelegramSeriesDef(
    val id: String,
    val chatId: Long,
    val chatTitle: String,
    val name: String,
    val keywords: List<String> = emptyList(),
    val tmdbId: Int? = null,
    val poster: String? = null,
    val background: String? = null,
    val overview: String? = null,
    val year: Int? = null,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val isCustom: Boolean get() = keywords.isNotEmpty()
}

/** One video post: a file of an episode. Files are looked up again by message when played (file ids live per session). */
@Serializable
data class TelegramEpisodeFile(
    val messageId: Long,
    val date: Int,
    val fileName: String,
    val caption: String,
    val sizeBytes: Long,
    val durationSec: Int = 0,
    val season: Int? = null,
    val episode: Int? = null,
    val part: Int? = null
)

@Serializable
data class TelegramSeriesIndex(
    val seriesId: String,
    val files: List<TelegramEpisodeFile> = emptyList(),
    val newestMessageId: Long = 0,
    val scannedAtMs: Long = 0
)

@Serializable
internal data class TelegramSeriesState(
    val series: List<TelegramSeriesDef> = emptyList(),
    val indexes: List<TelegramSeriesIndex> = emptyList()
)

/** An episode as shown in the app, after the files were sorted into seasons. */
data class TelegramEpisode(
    val season: Int,
    val episode: Int,
    val title: String,
    val files: List<TelegramEpisodeFile>
) {
    val key: String get() = "$season/$episode"
}

/** A channel or group of the viewer's, offered when adding a series. */
data class TelegramChannel(
    val chatId: Long,
    val title: String,
    val isChannel: Boolean
)
