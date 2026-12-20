package com.nuvio.tv.features.ilvod


/** Channel 14's own VOD service (Univtec "insight" API, the same one vod.c14.co.il uses). */
class UnivtecVod(
    private val http: IlVodHttp,
    override val id: String,
    override val label: String,
    private val tenant: String,
    private val origin: String,
    private val catalogPath: String
) : IlVodProvider {

    override fun shows(): List<IlVodShow> {
        val page = http.json(API + catalogPath, headers) ?: return emptyList()
        val items = page.optJSONArray("items").objects()
            .ifEmpty { page.optJSONArray("sections").objects().flatMap { it.optJSONArray("items").objects() } }
        return items.mapNotNull { item ->
            val showId = item.str("id") ?: return@mapNotNull null
            val title = item.str("title") ?: item.str("name") ?: return@mapNotNull null
            val type = item.str("type").orEmpty()
            if (type in CLIP_TYPES) return@mapNotNull null
            IlVodShow(
                provider = id,
                key = showId,
                title = title,
                description = item.str("description").orEmpty(),
                poster = item.str("optimizedPoster") ?: item.str("poster") ?: item.str("image"),
                background = item.str("optimizedImage") ?: item.str("image")
            )
        }.distinctBy { it.key }
    }

    override fun episodes(show: IlVodShow): List<IlVodEpisode> {
        val series = http.json("${API}pages/series/${show.key}", headers) ?: return emptyList()
        // Seasons come newest first (often one per month); number them oldest first.
        return series.optJSONArray("seasons").objects().reversed().flatMapIndexed { index, season ->
            season.optJSONArray("episodes").objects()
                .sortedBy { it.optLong("date", 0L) }
                .mapIndexedNotNull { position, episode ->
                    val url = episode.str("videoUrl") ?: return@mapIndexedNotNull null
                    IlVodEpisode(
                        season = index + 1,
                        episode = position + 1,
                        title = episode.str("title").orEmpty(),
                        description = episode.str("description").orEmpty(),
                        thumbnail = episode.str("optimizedImage") ?: episode.str("image"),
                        released = episode.optLong("date", 0L).takeIf { it > 0 }?.let { ReshetVod.isoDate(it / 1000) },
                        playRef = url
                    )
                }
        }
    }

    override fun resolve(playRef: String): IlVodPlayback? {
        if (!playRef.startsWith("https://")) return null
        return IlVodPlayback(
            playRef,
            mapOf("User-Agent" to IlVodHttp.BROWSER_UA, "Referer" to "$origin/", "Origin" to origin)
        )
    }

    private val headers: Map<String, String>
        get() = mapOf(
            "origin" to origin,
            "referer" to "$origin/",
            "platform" to "web",
            "x-device-type" to "web",
            "x-tenant-id" to tenant,
            "accept" to "*/*"
        )

    companion object {
        private const val API = "https://insight-api-shared.univtec.com/interface/"
        private val CLIP_TYPES = setOf("clips", "vod", "channel", "episodes", "episode")

        fun channel14(http: IlVodHttp) =
            UnivtecVod(http, "c14", "ערוץ 14", "channel14", "https://vod.c14.co.il", "pages/66d85aaa6e9a9c00237dec06")
    }
}
