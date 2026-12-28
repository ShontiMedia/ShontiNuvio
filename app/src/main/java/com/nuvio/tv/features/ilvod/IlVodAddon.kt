package com.nuvio.tv.features.ilvod

import android.content.Context
import android.util.Base64
import android.util.Log
import com.nuvio.tv.BuildConfig
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

/**
 * ShontiNuvio "ערוצי ישראל" add-on, answered on the device.
 *
 * The add-on lives at [BASE] (the site serves the same add-on for other players), so it can be installed
 * in the account and used in folders like any add-on. In this app every request to it is answered here,
 * from the channels' own sites over the viewer's own connection, the way Israeli VOD apps do it.
 * Play links ([BASE]/play/...) are resolved only when playback starts, so tickets are always fresh.
 */
object IlVodAddon {
    const val BASE = "https://shonti-nuvio.dev/api/public/ilvod"
    private const val HOST = "shonti-nuvio.dev"
    private const val PATH = "/api/public/ilvod/"
    private const val TAG = "IlVod"
    const val ADDON_ID = "org.shonti.ilvod"
    const val SOURCE_NAME = "ערוצי ישראל"
    private const val PAGE_SIZE = 100

    @Volatile private var cacheDir: java.io.File? = null

    private val lookupClient by lazy {
        OkHttpClient.Builder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
    }
    private val catalog by lazy { IlVodCatalog(IlVodHttp(lookupClient), cacheDir) }

    fun init(context: Context) {
        cacheDir = java.io.File(context.cacheDir, "ilvod")
        IlVodLog.sink = { message, error -> Log.w(TAG, message, error) }
    }

    fun isAddonUrl(url: String): Boolean = url.startsWith(BASE)

    /** For the add-on client: answers manifest, catalog, meta, stream and play requests locally. */
    val interceptor = Interceptor { chain ->
        val request = chain.request()
        val url = request.url
        if (url.host != HOST || !url.encodedPath.startsWith(PATH)) return@Interceptor chain.proceed(request)
        val route = url.encodedPath.removePrefix(PATH)
        if (route.startsWith("play/")) return@Interceptor play(chain, route)
        val body = runCatching { answer(route) }.getOrElse { Log.w(TAG, "answer $route", it); null }
            ?: return@Interceptor chain.proceed(request)
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Cache-Control", "no-store")
            .body(body.toString().toResponseBody(JSON))
            .build()
    }

    /** Player side: swaps the play link for the channel's real stream (fresh ticket) and fetches that. */
    private fun play(chain: Interceptor.Chain, route: String): Response {
        val request = chain.request()
        val parts = route.removePrefix("play/").removeSuffix(".m3u8").split('/')
        val playback = if (parts.size == 2) {
            runCatching { catalog.provider(parts[0])?.resolve(decodeRef(parts[1])) }.getOrNull()
        } else {
            null
        }
        if (playback == null) {
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(404)
                .message("Not found")
                .body("".toResponseBody(JSON))
                .build()
        }
        val real = request.newBuilder().url(playback.url).apply {
            playback.headers.forEach { (k, v) -> if (request.header(k) == null) header(k, v) }
        }.build()
        return chain.proceed(real)
    }

    private fun answer(route: String): JSONObject? {
        val decoded = URLDecoder.decode(route, "UTF-8")
        return when {
            decoded == "manifest.json" -> manifest()
            decoded.startsWith("catalog/") -> catalog(decoded.removePrefix("catalog/").removeSuffix(".json"))
            decoded.startsWith("meta/") -> meta(decoded.removePrefix("meta/").removeSuffix(".json"))
            decoded.startsWith("stream/") -> streams(decoded.removePrefix("stream/").removeSuffix(".json"))
            else -> null
        }
    }

    fun manifest(): JSONObject = JSONObject()
        .put("id", ADDON_ID)
        .put("version", "1.0.0")
        .put("name", SOURCE_NAME)
        .put("description", "תכניות כאן, קשת 12, רשת 13, כאן חינוכית וערוץ 14 ישר מאתרי הערוצים")
        .put("logo", "https://shonti-nuvio.dev/favicon.ico")
        .put("types", JSONArray().put("series"))
        .put("idPrefixes", JSONArray().put("ilvod:").put("tt").put("tmdb:"))
        .put(
            "resources", JSONArray()
                .put("catalog")
                .put(JSONObject().put("name", "meta").put("types", JSONArray().put("series")).put("idPrefixes", JSONArray().put("ilvod:")))
                .put(JSONObject().put("name", "stream").put("types", JSONArray().put("series")).put("idPrefixes", JSONArray().put("ilvod:").put("tt").put("tmdb:")))
        )
        .put("catalogs", JSONArray().apply {
            catalog.providers.forEach { p ->
                put(
                    JSONObject().put("type", "series").put("id", "ilvod_${p.id}").put("name", p.label).put("showInHome", false)
                        .put("extra", JSONArray().put(JSONObject().put("name", "search")).put(JSONObject().put("name", "skip")))
                )
            }
        })
        .put("behaviorHints", JSONObject().put("configurable", false))

    /** catalog/series/ilvod_keshet[/search=..&skip=..], or one genre of it: catalog/series/ilvod_keshet.drama */
    private fun catalog(route: String): JSONObject? {
        val parts = route.split('/')
        if (parts.size < 2) return null
        val (providerId, genre) = IlVodGenres.parseCatalogId(parts[1]) ?: return null
        catalog.provider(providerId) ?: return null
        val extra = parts.getOrNull(2).orEmpty().split('&').mapNotNull {
            val k = it.substringBefore('=', "")
            if (k.isEmpty()) null else k to it.substringAfter('=')
        }.toMap()
        val skip = extra["skip"]?.toIntOrNull() ?: 0
        val search = extra["search"]?.let(IlVodCatalog::normalize).orEmpty()
        val list = (if (genre == null) catalog.shows(providerId) else catalog.shows(providerId, genre))
            .filter { search.isEmpty() || IlVodCatalog.normalize(it.title).contains(search) }
        val metas = JSONArray()
        // A genre comes whole: its tab asks for no more pages.
        list.drop(skip).take(if (genre == null) PAGE_SIZE else Int.MAX_VALUE).forEach { metas.put(preview(it)) }
        return JSONObject().put("metas", metas)
    }

    private fun preview(show: IlVodShow): JSONObject = JSONObject()
        .put("id", "ilvod:${show.provider}:${show.key}")
        .put("type", "series")
        .put("name", show.title)
        .put("poster", show.poster ?: show.background ?: "")
        .put("posterShape", "poster")
        .put("background", show.background ?: show.poster ?: "")
        .put("description", show.description)

    /** meta/series/ilvod:keshet:<key> */
    private fun meta(route: String): JSONObject? {
        val id = route.substringAfter('/')
        val (providerId, key) = parseShowId(id) ?: return null
        val show = catalog.show(providerId, key) ?: return null
        val label = catalog.provider(providerId)?.label.orEmpty()
        val videos = JSONArray()
        catalog.episodes(show).forEach { ep ->
            videos.put(
                JSONObject()
                    .put("id", "ilvod:$providerId:$key:${ep.season}:${ep.episode}")
                    .put("title", ep.title.ifBlank { "פרק ${ep.episode}" })
                    .put("season", ep.season)
                    .put("episode", ep.episode)
                    .put("overview", ep.description)
                    .put("thumbnail", ep.thumbnail ?: "")
                    .apply { ep.released?.let { put("released", "${it}T00:00:00.000Z") } }
            )
        }
        val meta = preview(show)
            .put("videos", videos)
            .put("genres", JSONArray().put(label))
            .put("releaseInfo", label)
        return JSONObject().put("meta", meta)
    }

    /** stream/series/<id> for our own ids and for any Israeli show by its tt/tmdb id. */
    private fun streams(route: String): JSONObject {
        val type = route.substringBefore('/')
        val id = route.substringAfter('/')
        val result = JSONArray()
        if (!type.equals("series", true) && !type.equals("tv", true)) return JSONObject().put("streams", result)
        val episodeMatch = EPISODE_SUFFIX.find(id)
        if (episodeMatch == null) return JSONObject().put("streams", result)
        val season = episodeMatch.groupValues[1].toInt()
        val episode = episodeMatch.groupValues[2].toInt()
        val showId = id.removeRange(episodeMatch.range)
        val own = showId.startsWith("ilvod:")
        var airDate: String? = null
        val shows = if (own) {
            listOfNotNull(parseShowId(showId)?.let { (p, k) -> catalog.show(p, k) })
        } else {
            val names = israeliNames(showId) ?: return JSONObject().put("streams", result)
            catalog.match(names).also { found ->
                // TMDB seasons are not the channel's seasons: the episode is found by its air date
                if (found.isNotEmpty()) airDate = tvIds[showId]?.let { tmdbAirDate(it, season, episode) }
            }
        }
        shows.forEach { show ->
            val list = catalog.episodes(show)
            val ep = (if (own) list.firstOrNull { it.season == season && it.episode == episode }
            else IlVodEpisodeMatch.pick(list, season, episode, airDate)) ?: return@forEach
            streamsFor(show, ep).forEach { result.put(it) }
        }
        return JSONObject().put("streams", result)
    }

    /**
     * Kan posts many episodes on YouTube AND on its own site; YouTube geo-blocks them on networks it places outside Israel
     * (2026-12-20, קופה ראשית S6E13). The channel's own stream comes first, the YouTube copy after it.
     */
    private fun streamsFor(show: IlVodShow, ep: IlVodEpisode): List<JSONObject> = listOfNotNull(
        stream(show, ep.copy(youtubeId = null)),
        ep.youtubeId?.let { stream(show, ep.copy(playRef = null)) },
    )

    private fun stream(show: IlVodShow, ep: IlVodEpisode): JSONObject? {
        val label = catalog.provider(show.provider)?.label ?: return null
        val title = buildString {
            append(show.title.ifBlank { label })
            append(" · עונה ${ep.season} פרק ${ep.episode}")
            if (ep.title.isNotBlank()) append("\n").append(ep.title)
            append("\nישר מאתר $label")
        }
        val stream = JSONObject()
            .put("name", "$SOURCE_NAME\n$label")
            .put("title", title)
            .put("description", title)
        if (ep.youtubeId != null) {
            return stream.put("ytId", ep.youtubeId)
        }
        val ref = ep.playRef ?: return null
        return stream
            .put("url", "$BASE/play/${show.provider}/${encodeRef(ref)}.m3u8")
            .put(
                "behaviorHints", JSONObject()
                    .put("notWebReady", true)
                    .put("bingeGroup", "ilvod-${show.provider}-${show.key}")
                    .put("proxyHeaders", JSONObject().put("request", JSONObject(playHeaders(show.provider))))
            )
    }

    private fun playHeaders(providerId: String): Map<String, String> = when (providerId) {
        "keshet" -> mapOf("User-Agent" to IlVodHttp.BROWSER_UA, "Referer" to "https://www.mako.co.il/")
        "reshet" -> mapOf("User-Agent" to IlVodHttp.BROWSER_UA, "Referer" to "https://13tv.co.il/")
        "c14" -> mapOf("User-Agent" to IlVodHttp.BROWSER_UA, "Referer" to "https://vod.c14.co.il/")
        "kankids" -> mapOf("User-Agent" to IlVodHttp.BROWSER_UA, "Referer" to "https://www.kankids.org.il/")
        else -> mapOf("User-Agent" to IlVodHttp.BROWSER_UA, "Referer" to "https://www.kan.org.il/")
    }

    private fun parseShowId(id: String): Pair<String, String>? {
        val parts = id.split(':')
        if (parts.size != 3 || parts[0] != "ilvod" || parts[2].isBlank()) return null
        return parts[1] to parts[2]
    }

    private fun encodeRef(ref: String): String =
        Base64.encodeToString(ref.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun decodeRef(encoded: String): String =
        String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))

    private val names = ConcurrentHashMap<String, List<String>>()
    private val tvIds = ConcurrentHashMap<String, Int>()
    private val airDates = ConcurrentHashMap<String, Map<Int, String>>()

    /** TMDB air date of one episode ("2024-11-29"), or null when TMDB has none. */
    private fun tmdbAirDate(tvId: Int, season: Int, episode: Int): String? {
        val cacheKey = "$tvId:$season"
        val dates = airDates[cacheKey] ?: run {
            val key = BuildConfig.TMDB_API_KEY.trim().ifEmpty { return null }
            val body = tmdb("https://api.themoviedb.org/3/tv/$tvId/season/$season?api_key=$key&language=he-IL") ?: return null
            val eps = body.optJSONArray("episodes") ?: JSONArray()
            val map = (0 until eps.length()).mapNotNull { i ->
                val e = eps.optJSONObject(i) ?: return@mapNotNull null
                val date = e.str("air_date") ?: return@mapNotNull null
                e.optInt("episode_number", 0).takeIf { it > 0 }?.let { it to date }
            }.toMap()
            if (airDates.size > 2000) airDates.clear()
            airDates[cacheKey] = map
            map
        }
        return dates[episode]
    }

    /**
     * Hebrew names of a show, only when TMDB says it is Israeli (Hebrew original or made in Israel), so
     * foreign shows never wake the channel sites.
     */
    private fun israeliNames(showId: String): List<String>? {
        names[showId]?.let { return it.ifEmpty { null } }
        val key = BuildConfig.TMDB_API_KEY.trim().ifEmpty { return null }
        val tv: JSONObject? = when {
            showId.startsWith("tt") -> tmdb(
                "https://api.themoviedb.org/3/find/$showId?api_key=$key&external_source=imdb_id&language=he-IL"
            )?.optJSONArray("tv_results")?.optJSONObject(0)
            showId.startsWith("tmdb:") -> showId.removePrefix("tmdb:").toIntOrNull()?.let {
                tmdb("https://api.themoviedb.org/3/tv/$it?api_key=$key&language=he-IL")
            }
            else -> null
        }
        if (tv == null) return null
        val countries = (tv.optJSONArray("origin_country") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) } }
        val israeli = tv.optString("original_language") == "he" || "IL" in countries
        val found = if (israeli) listOfNotNull(tv.str("name"), tv.str("original_name")).distinct() else emptyList()
        tv.optInt("id", 0).takeIf { it > 0 }?.let { tvIds[showId] = it }
        names[showId] = found
        return found.ifEmpty { null }
    }

    private fun tmdb(url: String): JSONObject? = try {
        lookupClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string()?.let(::JSONObject) else null
        }
    } catch (e: Exception) {
        Log.w(TAG, "tmdb lookup failed", e)
        null
    }

    private val EPISODE_SUFFIX = Regex(""":(\d+):(\d+)$""")
    private val JSON = "application/json".toMediaType()
}
