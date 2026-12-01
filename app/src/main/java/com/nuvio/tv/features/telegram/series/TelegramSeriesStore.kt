package com.nuvio.tv.features.telegram.series

import android.content.Context
import android.util.Log
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * ShontiNuvio: the viewer's Telegram series and what was found in their channels, on this device only
 * (like the Telegram sign-in itself, it is not part of the Nuvio account).
 */
object TelegramSeriesStore {
    private const val TAG = "TelegramSeries"
    private const val FILE_NAME = "telegram_series.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private var file: File? = null
    private var postersDir: File? = null
    private val state = MutableStateFlow(TelegramSeriesState())

    /** Bumps on every change, for screens that list the series. */
    private val mutableRevision = MutableStateFlow(0)
    val revision: StateFlow<Int> = mutableRevision.asStateFlow()

    fun initialize(context: Context) {
        synchronized(lock) {
            if (file != null) return
            file = File(context.filesDir, FILE_NAME)
            postersDir = File(context.filesDir, "telegram_posters").apply { mkdirs() }
            state.value = runCatching {
                file?.takeIf { it.exists() }?.readText()?.let { json.decodeFromString(TelegramSeriesState.serializer(), it) }
            }.onFailure { Log.w(TAG, "Unable to read Telegram series", it) }.getOrNull() ?: TelegramSeriesState()
        }
    }

    fun posterFile(seriesId: String): File? = postersDir?.let { File(it, "${seriesId.filter { c -> c.isLetterOrDigit() }}.jpg") }

    fun series(): List<TelegramSeriesDef> = state.value.series.sortedByDescending { it.createdAtMs }

    fun find(seriesId: String): TelegramSeriesDef? = state.value.series.firstOrNull { it.id == seriesId }

    fun index(seriesId: String): TelegramSeriesIndex? = state.value.indexes.firstOrNull { it.seriesId == seriesId }

    fun episodes(seriesId: String): List<TelegramEpisode> =
        TelegramEpisodeParser.episodes(index(seriesId)?.files.orEmpty())

    fun save(def: TelegramSeriesDef) = update { current ->
        current.copy(series = current.series.filterNot { it.id == def.id } + def)
    }

    fun saveIndex(index: TelegramSeriesIndex) = update { current ->
        if (current.series.none { it.id == index.seriesId }) return@update current
        current.copy(indexes = current.indexes.filterNot { it.seriesId == index.seriesId } + index)
    }

    fun remove(seriesId: String) {
        posterFile(seriesId)?.delete()
        update { current ->
            current.copy(
                series = current.series.filterNot { it.id == seriesId },
                indexes = current.indexes.filterNot { it.seriesId == seriesId }
            )
        }
    }

    /** Telegram was disconnected: the series came from that account, so they go too. */
    fun clear() {
        postersDir?.listFiles()?.forEach { it.delete() }
        update { TelegramSeriesState() }
    }

    private fun update(transform: (TelegramSeriesState) -> TelegramSeriesState) {
        synchronized(lock) {
            val next = transform(state.value)
            if (next == state.value) return
            state.value = next
            runCatching { file?.writeText(json.encodeToString(TelegramSeriesState.serializer(), next)) }
                .onFailure { Log.w(TAG, "Unable to save Telegram series", it) }
        }
        mutableRevision.value++
    }
}
