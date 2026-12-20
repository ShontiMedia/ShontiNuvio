package com.nuvio.tv.features.ilvod

/**
 * ShontiNuvio: Israeli shows straight from the broadcasters' own sites (Keshet 12 / mako, Reshet 13,
 * Kan 11, Kan educational, Channel 14), run on the device like other Israeli apps do: the sites answer
 * a home connection in Israel, not a server.
 */
data class IlVodShow(
    val provider: String,
    /** Provider's own key for the show (page path, program id, series id). No ':' inside. */
    val key: String,
    val title: String,
    val description: String = "",
    val poster: String? = null,
    val background: String? = null
)

data class IlVodEpisode(
    val season: Int,
    val episode: Int,
    val title: String,
    val description: String = "",
    val thumbnail: String? = null,
    /** yyyy-MM-dd when known. */
    val released: String? = null,
    /** Provider's own play reference, resolved to a link only when the viewer presses play. */
    val playRef: String? = null,
    /** Full episodes some channels (Kan) publish on YouTube. */
    val youtubeId: String? = null
)

data class IlVodPlayback(val url: String, val headers: Map<String, String>)

interface IlVodProvider {
    /** Short id used in catalog and video ids, for example "keshet". */
    val id: String

    /** Hebrew channel name shown to the viewer. */
    val label: String

    fun shows(): List<IlVodShow>

    fun episodes(show: IlVodShow): List<IlVodEpisode>

    fun resolve(playRef: String): IlVodPlayback?
}

/**
 * The channel episode for a TMDB/IMDb season+episode. TMDB and the channel sites number seasons differently
 * (הכרישים: TMDB season 6 is mako season 4), so when TMDB gives the episode's air date the channel episode that
 * aired within 3 days wins. The same season+episode is used only when its own date is not years away (another season).
 * Same rule as the site (src/lib/ilvod/addon.ts pickEpisode).
 */
object IlVodEpisodeMatch {
    private fun day(date: String): Long? =
        runCatching { java.time.LocalDate.parse(date.take(10)).toEpochDay() }.getOrNull()

    fun pick(list: List<IlVodEpisode>, season: Int, episode: Int, airDate: String?): IlVodEpisode? {
        val same = list.firstOrNull { it.season == season && it.episode == episode }
        val air = airDate?.let(::day) ?: return same
        val best = list
            .mapNotNull { x -> x.released?.let(::day)?.let { d -> x to kotlin.math.abs(d - air) } }
            .filter { it.second <= 3 }
            // same day first, then the same episode number, then the nearer number
            .minByOrNull { it.second * 1000 + kotlin.math.abs(it.first.episode - episode) }
            ?.first
        if (best != null) return best
        if (same == null) return null
        // a site's own date can be the upload date, weeks after the broadcast; years apart it is another season
        val sameDay = same.released?.let(::day) ?: return same
        return if (kotlin.math.abs(sameDay - air) <= 180) same else null
    }
}
