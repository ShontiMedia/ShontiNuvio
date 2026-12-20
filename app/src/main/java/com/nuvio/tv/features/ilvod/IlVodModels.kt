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
