package com.nuvio.tv.data.mediaserver.telegram

import android.util.Log
import com.nuvio.tv.data.mediaserver.ServerConnection
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.ServerSignIn
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramRepository
import com.nuvio.tv.features.telegram.series.TelegramSeriesArtwork
import com.nuvio.tv.features.telegram.series.TelegramSeriesCloud
import com.nuvio.tv.features.telegram.series.TelegramSeriesDef
import com.nuvio.tv.features.telegram.series.TelegramSeriesIndex
import com.nuvio.tv.features.telegram.series.TelegramSeriesScanner
import com.nuvio.tv.features.telegram.series.TelegramSeriesStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import okhttp3.OkHttpClient

/**
 * ShontiNuvio: what the Shonti page does with Telegram series: add (artwork, save, first scan), rescan, remove.
 * The first series adds the local "טלגרם" media server, so the series get a home row; the last one removes it.
 */
@Singleton
class TelegramSeriesManager @Inject constructor(
    private val repository: ServerRepository,
    okHttpClient: OkHttpClient
) {
    private val artwork = TelegramSeriesArtwork(okHttpClient)

    private val provider: TelegramSeriesProvider?
        get() = repository.providers.filterIsInstance<TelegramSeriesProvider>().firstOrNull()

    fun newDef(chatId: Long, chatTitle: String, name: String, keywords: List<String>): TelegramSeriesDef =
        TelegramSeriesDef(
            id = if (keywords.isEmpty()) "ch$chatId".replace("-", "m") else "cu" + Random.nextLong().toULong().toString(16),
            chatId = chatId,
            chatTitle = chatTitle,
            name = name.trim().ifEmpty { chatTitle },
            keywords = keywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        )

    suspend fun preview(def: TelegramSeriesDef): TelegramSeriesIndex = TelegramSeriesScanner.preview(def)

    /** Saves [def] with its artwork and [scanned] episodes (from the preview), or starts the first scan. */
    suspend fun add(def: TelegramSeriesDef, scanned: TelegramSeriesIndex?) {
        val found = runCatching { artwork.lookup(def.name, def.keywords) }.getOrNull()
        val saved = def.copy(
            tmdbId = found?.tmdbId,
            poster = found?.poster,
            background = found?.background,
            overview = found?.overview,
            year = found?.year
        )
        if (saved.poster == null) {
            TelegramSeriesStore.posterFile(saved.id)?.let { runCatching { TelegramSeriesScanner.saveChatPhoto(saved.chatId, it) } }
        }
        TelegramSeriesStore.save(saved)
        if (scanned != null) TelegramSeriesStore.saveIndex(scanned.copy(seriesId = saved.id)) else TelegramSeriesScanner.refresh(saved)
        ensureConnection()
        TelegramSeriesCloud.pushUpsert(saved)
    }

    /** A series the viewer added on another of their devices (TelegramSeriesCloud): saved here and scanned. */
    suspend fun addFromCloud(remote: TelegramSeriesDef) {
        val base = newDef(remote.chatId, remote.chatTitle, remote.name, remote.keywords)
        val found = if (remote.poster == null) runCatching { artwork.lookup(base.name, base.keywords) }.getOrNull() else null
        val saved = base.copy(
            tmdbId = remote.tmdbId ?: found?.tmdbId,
            poster = remote.poster ?: found?.poster,
            background = remote.background ?: found?.background,
            overview = remote.overview ?: found?.overview,
            year = remote.year ?: found?.year,
            createdAtMs = remote.createdAtMs
        )
        if (saved.poster == null) {
            TelegramSeriesStore.posterFile(saved.id)?.let { runCatching { TelegramSeriesScanner.saveChatPhoto(saved.chatId, it) } }
        }
        TelegramSeriesStore.save(saved)
        TelegramSeriesScanner.refresh(saved)
        ensureConnection()
    }

    fun rescan(def: TelegramSeriesDef) {
        TelegramSeriesScanner.refresh(def, full = true)
    }

    fun remove(seriesId: String, fromCloud: Boolean = false) {
        if (!fromCloud) TelegramSeriesStore.find(seriesId)?.let { TelegramSeriesCloud.pushDelete(it) }
        TelegramSeriesStore.remove(seriesId)
        if (TelegramSeriesStore.series().isEmpty()) removeConnection()
    }

    /** Telegram was disconnected from the app. */
    fun clear() {
        TelegramSeriesStore.clear()
        removeConnection()
    }

    /** Re-adds the media server when series exist but it was removed (e.g. from the media servers page). */
    suspend fun ensureConnection(): ServerConnection? {
        connection()?.let { return it }
        val provider = provider ?: return null
        val user = TelegramRepository.authState.value as? TelegramAuthState.Ready
        return runCatching {
            repository.connect(provider) {
                ServerSignIn(
                    address = "telegram://local",
                    serverName = TelegramSeriesProvider.CONNECTION_NAME,
                    serverId = TelegramSeriesProvider.ID,
                    userId = (user?.userId ?: 0L).toString(),
                    userName = user?.firstName.orEmpty(),
                    token = "tdlib"
                )
            }
        }.onFailure { Log.w("TelegramSeries", "Unable to add the Telegram media server", it) }.getOrNull()
    }

    private fun connection(): ServerConnection? {
        repository.ensureLoaded()
        return repository.uiState.value.connections.firstOrNull { it.providerId == TelegramSeriesProvider.ID }
    }

    private fun removeConnection() {
        connection()?.let { repository.remove(it.id) }
    }
}
