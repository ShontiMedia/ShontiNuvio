package com.nuvio.app.features.player

import com.nuvio.app.features.addons.encodeAddonPathSegment
import com.nuvio.app.shonti.heEn

/**
 * ShontiNuvio: in-player "search more Hebrew subtitles" (same as the TV app's ShontiSubtitleSearch).
 * shonti-nuvio.dev/api/public/hebsubs/search answers in the Stremio subtitles format with every human Hebrew
 * subtitle we know for the title/episode, best match for the file first.
 */
internal object ShontiHebrewSubtitleSearch {
    private const val BASE = "https://shonti-nuvio.dev/api/public/hebsubs/search"
    const val ADDON_ID = "shonti.hebsubs.search"
    val ADDON_NAME: String get() = heEn("Shonti חיפוש", "Shonti search")
    val LABEL: String get() = heEn("🔎 חיפוש כתוביות עבריות נוספות", "🔎 Search more Hebrew subtitles")
    val LABEL_SEARCHING: String get() = heEn("🔎 מחפש כתוביות עבריות…", "🔎 Searching Hebrew subtitles…")

    fun isAvailable(videoId: String?): Boolean = videoId?.startsWith("tt") == true

    fun url(type: String, videoId: String, filename: String?): String? {
        if (!isAvailable(videoId)) return null
        val t = if (type.equals("movie", ignoreCase = true)) "movie" else "series"
        val extra = filename?.trim()?.takeIf { it.isNotBlank() }
            ?.let { "/filename=" + it.encodeAddonPathSegment() }
            .orEmpty()
        return "$BASE/$t/$videoId$extra.json"
    }
}

/** Runs the Hebrew search for the playing title and adds the results to the subtitle list. */
internal fun PlayerScreenRuntime.searchShontiHebrewForActiveItem() {
    if (isNetworkOffline()) return
    val type = activeAddonSubtitleType.takeIf { it.isNotBlank() } ?: return
    val videoId = activeVideoId?.takeIf { it.isNotBlank() } ?: return
    SubtitleRepository.searchShontiHebrew(type, videoId, activeSubtitleExtras?.filename)
}
