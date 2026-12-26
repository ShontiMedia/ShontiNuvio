package com.nuvio.tv.features.ilvod

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * Kan (public broadcaster): the Kan app's own catalog API. Many full episodes are on Kan's YouTube
 * channel (the API gives the video id); the rest play from the episode page on kan.org.il.
 */
class KanVod(
    private val http: IlVodHttp,
    override val id: String,
    override val label: String,
    private val categories: List<String>,
    private val site: String
) : IlVodProvider {

    override fun shows(): List<IlVodShow> = categories.flatMap { category ->
        (0 until MAX_PAGES).asSequence()
            .map { page -> entries("$API/subClass?from=${page * PAGE + 1}&id=$category") }
            .takeWhile { it.isNotEmpty() }
            .flatten()
            .mapNotNull { entry ->
                val programId = entry.str("id")?.takeIf { it.all(Char::isDigit) } ?: return@mapNotNull null
                val title = entry.str("title") ?: return@mapNotNull null
                val kind = entry.optJSONObject("type")?.str("value").orEmpty()
                if (kind == "video" || kind == "youtube") return@mapNotNull null
                IlVodShow(
                    provider = id,
                    key = programId,
                    title = title,
                    description = entry.str("description").orEmpty(),
                    poster = image(entry, "image_base_1x1") ?: image(entry, "image_base"),
                    background = image(entry, "image_base") ?: image(entry, "image_base_16x9"),
                    // "דרמה, מתח"
                    genres = entry.optJSONObject("extensions")?.optJSONObject("analyticsCustomProperties")
                        ?.str("program_genre").orEmpty()
                        .split(',').map(String::trim).filterTo(HashSet()) { it.isNotEmpty() && it != "null" }
                )
            }
            .toList()
    }.distinctBy { it.key }

    override fun episodes(show: IlVodShow): List<IlVodEpisode> {
        val raw = (0 until MAX_PAGES).asSequence()
            .map { page -> entries("$API/program?id=${show.key}&from=${page * PAGE + 1}") }
            .takeWhile { it.isNotEmpty() }
            .flatMap { list -> list.asSequence() }
            .distinctBy { it.str("id") }
            .toList()
        val parsed = raw.mapNotNull { entry ->
            val analytics = entry.optJSONObject("extensions")?.optJSONObject("analyticsCustomProperties")
            if (analytics?.str("document_type") == "Program") return@mapNotNull null
            val title = entry.optJSONObject("extensions")?.optJSONObject("on_demand")?.str("title")
                ?: entry.str("title") ?: return@mapNotNull null
            if (title.contains("טריילר") || title.contains("פרומו")) return@mapNotNull null
            val content = entry.optJSONObject("content")
            val youtube = content?.takeIf { it.str("type") == "youtube-id" }?.str("src")
            val page = entry.optJSONObject("link")?.str("href")
            val mainId = entry.optJSONObject("extensions")?.str("mainid")
            if (youtube == null && page == null) return@mapNotNull null
            val named = titleSeasonEpisode(title)
            Parsed(
                season = named?.first ?: analytics?.optInt("season", 0)?.takeIf { it > 0 },
                episode = named?.second ?: analytics?.optInt("episode_number", 0)?.takeIf { it > 0 }
                    ?: EPISODE_NUMBER.find(title)?.groupValues?.get(1)?.toIntOrNull(),
                date = entry.str("published")?.take(10),
                episodeData = IlVodEpisode(
                    season = 0,
                    episode = 0,
                    title = title,
                    description = entry.str("description").orEmpty(),
                    thumbnail = image(entry, "image_base_16x9") ?: image(entry, "image_base"),
                    released = entry.str("published")?.take(10),
                    playRef = page?.let { "$it|${mainId.orEmpty()}" },
                    youtubeId = youtube
                )
            )
        }
        val seen = HashSet<String>()
        val numbered = parsed.filter { it.episode != null }
        val withNumbers = if (numbered.size >= parsed.size / 2 && numbered.isNotEmpty()) {
            numbered.map { it.episodeData.copy(season = it.season ?: 1, episode = it.episode!!) }
        } else {
            parsed.sortedBy { it.date.orEmpty() }
                .mapIndexed { index, p -> p.episodeData.copy(season = 1, episode = index + 1) }
        }
        return withNumbers.filter { seen.add("${it.season}:${it.episode}") }
            .sortedWith(compareBy({ it.season }, { it.episode }))
    }

    override fun resolve(playRef: String): IlVodPlayback? {
        val pageUrl = playRef.substringBefore('|').replace("?app=true", "")
        if (!pageUrl.startsWith("https://")) return null
        val origin = Regex("""^https://[^/]+""").find(pageUrl)?.value ?: site
        val pageHeaders = mapOf(
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Referer" to "$origin/"
        )
        val html = http.get(pageUrl, pageHeaders) ?: return null
        // Header values must be ASCII: Hebrew page paths are sent percent-encoded.
        val referer = pageUrl.substringBefore('?').let { if (it.endsWith("/")) it else "$it/" }
            .let { it.toHttpUrlOrNull()?.toString() ?: "$origin/" }
        val playHeaders = mapOf(
            "User-Agent" to IlVodHttp.BROWSER_UA,
            "Referer" to referer,
            "Origin" to origin
        )
        val candidates = LinkedHashSet<String>()
        PAGE_LINKS.forEach { regex ->
            regex.findAll(html).forEach { match -> clean(match.groupValues[1])?.let(candidates::add) }
        }
        ENTRY_ID.findAll(html).forEach { match ->
            candidates += "https://r.il.cdn-redge.media/webcache/gorigin/hls/oil/kancdn/vod/${match.groupValues[1]}" +
                "/LIBCODER_SMOOTH_1080_KAN/Manifest.ism/playlist.m3u8?fmp4"
        }
        val url = candidates.firstOrNull { isPlaylist(it, playHeaders) } ?: return null
        return IlVodPlayback(url, playHeaders)
    }

    private fun isPlaylist(url: String, headers: Map<String, String>): Boolean =
        http.get(url, headers)?.contains("#EXTM3U") == true

    private fun clean(raw: String): String? {
        val url = raw.replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&").trim()
        val full = if (url.startsWith("//")) "https:$url" else url
        return full.takeIf { it.startsWith("http") && it.contains(".m3u8") }
    }

    private fun entries(url: String): List<JSONObject> =
        http.json(url, API_HEADERS)?.optJSONArray("entry").objects()

    private fun image(entry: JSONObject, key: String): String? =
        entry.optJSONArray("media_group").objects()
            .flatMap { it.optJSONArray("media_item").objects() }
            .firstOrNull { it.str("key") == key }?.str("src")

    private data class Parsed(val season: Int?, val episode: Int?, val date: String?, val episodeData: IlVodEpisode)

    companion object {
        private const val API = "https://mobapi.kan.org.il/api/mobile"
        private const val PAGE = 200
        private const val MAX_PAGES = 5
        private val API_HEADERS = mapOf(
            "Accept" to "application/json, text/plain, */*",
            "Referer" to "https://www.kan.org.il/",
            "Origin" to "https://www.kan.org.il"
        )
        private val EPISODE_NUMBER = Regex("""פרק\s*(\d+)""")
        private val PAGE_LINKS = listOf(
            Regex("""data-hls-url="([^"]+)""""),
            Regex(""""contentUrl"\s*:\s*"([^"]+)""""),
            Regex(""""hls"\s*:\s*"([^"]+)""""),
            Regex("""bynetURL:\s*"([^"]+)"""")
        )
        private val ENTRY_ID = Regex("""(?:entryId/|data-entryId=")(\d_[0-9a-zA-Z]+)""")

        fun kan11(http: IlVodHttp) = KanVod(http, "kan", "כאן 11", listOf("4444", "4464"), "https://www.kan.org.il")
        fun kanKids(http: IlVodHttp) = KanVod(http, "kankids", "כאן חינוכית", listOf("4462", "4453"), "https://www.kankids.org.il")
    }
}
