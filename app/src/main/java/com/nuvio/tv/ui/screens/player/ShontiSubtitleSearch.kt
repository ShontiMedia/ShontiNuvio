package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import com.nuvio.tv.shonti.heEn

/**
 * ShontiNuvio: in-player "search more Hebrew subtitles". A pseudo entry sits in the addon subtitle list; picking it
 * asks shonti-nuvio.dev/api/public/hebsubs/search for every Hebrew sub we know for this title/episode and adds them.
 */
internal object ShontiSubtitleSearch {
    const val SEARCH_URL = "shonti:hebsubs-search"
    private const val BASE = "https://shonti-nuvio.dev/api/public/hebsubs/search"

    fun entry(): Subtitle = Subtitle(
        id = "shonti-heb-search",
        url = SEARCH_URL,
        lang = "heb",
        addonName = "Shonti",
        addonLogo = null,
        label = heEn("🔎 חיפוש כתוביות עבריות נוספות", "🔎 Search more Hebrew subtitles"),
    )

    fun isSearch(subtitle: Subtitle) = subtitle.url == SEARCH_URL

    fun searchUrl(type: String, videoId: String, filename: String?): String? {
        if (!videoId.startsWith("tt")) return null
        val t = if (type == "movie") "movie" else "series"
        val id = URLEncoder.encode(videoId, "UTF-8")
        val extra = filename?.takeIf { it.isNotBlank() }
            ?.let { "/filename=" + URLEncoder.encode(it, "UTF-8") }
            .orEmpty()
        return "$BASE/$t/$id$extra.json"
    }

    suspend fun fetch(url: String): List<Subtitle> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 25_000
            }
            try {
                if (conn.responseCode != 200) return@runCatching emptyList()
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONObject(body).optJSONArray("subtitles") ?: return@runCatching emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val u = o.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                    Subtitle(
                        id = o.optString("id", "shonti-heb-search-$i"),
                        url = u,
                        lang = o.optString("lang", "heb"),
                        addonName = heEn("Shonti חיפוש", "Shonti search"),
                        addonLogo = null,
                        label = o.optString("label").takeIf { it.isNotBlank() },
                    )
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
    }
}

/** Shows the search entry in the subtitle panel for IMDb titles only (never in auto-selection: it lives outside addonSubtitles). */
internal fun PlayerRuntimeController.markShontiSubtitleSearch() {
    val request = buildSubtitleFetchRequest() ?: return
    val available = (request.videoId ?: request.id).startsWith("tt")
    _uiState.update { it.copy(shontiSubSearchAvailable = available) }
}

/** Runs the search and appends new results to the addon subtitle list. */
internal fun PlayerRuntimeController.runShontiSubtitleSearch() {
    val request = buildSubtitleFetchRequest() ?: return
    val url = ShontiSubtitleSearch.searchUrl(request.type, request.videoId ?: request.id, currentFilename) ?: return
    _uiState.update { it.copy(isLoadingAddonSubtitles = true) }
    scope.launch {
        val found = ShontiSubtitleSearch.fetch(url)
        _uiState.update { state ->
            val known = state.addonSubtitles.map { it.url }.toSet()
            val fresh = found.filter { it.url !in known }
            state.copy(
                addonSubtitles = state.addonSubtitles + fresh,
                isLoadingAddonSubtitles = false,
            )
        }
    }
}
