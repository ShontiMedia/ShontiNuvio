package com.nuvio.tv.features.ilvod

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Reshet 13: the 13tv site's own Kaltura OTT catalog (partner 5031) and Kaltura player links. */
class ReshetVod(private val http: IlVodHttp) : IlVodProvider {
    override val id = "reshet"
    override val label = "רשת 13"

    @Volatile private var ks: String? = null
    @Volatile private var ksExpirySec = 0L

    override fun shows(): List<IlVodShow> =
        listAssets("""{"objectType":"KalturaChannelFilter","idEqual":$ALL_SHOWS_CHANNEL,"kSql":"(and (or asset_type = '$TYPE_SERIES' ) )"}""")
            .mapNotNull { asset ->
                val seriesId = meta(asset, "SeriesID")?.takeIf { it.all(Char::isDigit) } ?: return@mapNotNull null
                val name = asset.str("name") ?: return@mapNotNull null
                IlVodShow(
                    provider = id,
                    key = seriesId,
                    title = name,
                    description = asset.str("description").orEmpty(),
                    poster = image(asset, "2x3", 400, 600) ?: image(asset, "Portrait_9_16", 400, 711)
                        ?: image(asset, "16x9", 640, 360),
                    background = image(asset, "16x9", 1280, 720) ?: image(asset, "Landscape", 1280, 720),
                    genres = asset.optJSONObject("tags")?.optJSONObject("Genre")?.optJSONArray("objects").objects()
                        .mapNotNull { it.str("value")?.trim() }.toSet()
                )
            }.distinctBy { it.key }

    override fun episodes(show: IlVodShow): List<IlVodEpisode> {
        val assets = listAssets(
            """{"objectType":"KalturaSearchAssetFilter","kSql":"(and SeriesID = '${show.key}' asset_type = '$TYPE_EPISODE')"}""",
            maxPages = 20
        )
        val seen = HashSet<String>()
        return assets.mapNotNull { asset ->
            val entryId = asset.str("entryId") ?: return@mapNotNull null
            val name = asset.str("name").orEmpty()
            val named = titleSeasonEpisode(name)
            val season = if (isSeasonExtra(name)) 0 else named?.first ?: metaInt(asset, "SeasonNumber") ?: 1
            val episode = named?.second ?: metaInt(asset, "EpisodeNumber") ?: return@mapNotNull null
            if (!seen.add("$season:$episode")) return@mapNotNull null
            IlVodEpisode(
                season = season,
                episode = episode,
                title = asset.str("name").orEmpty(),
                description = meta(asset, "LongSummary") ?: asset.str("description").orEmpty(),
                thumbnail = image(asset, "16x9", 640, 360) ?: image(asset, "Landscape", 640, 360),
                released = metaLong(asset, "CatalogStartDateTime")?.let(::isoDate),
                playRef = entryId
            )
        }.sortedWith(compareBy({ it.season }, { it.episode }))
    }

    override fun resolve(playRef: String): IlVodPlayback? {
        if (!ENTRY_ID.matches(playRef)) return null
        val body = """{"1":{"service":"session","action":"startWidgetSession","widgetId":"_$PARTNER_ID"},""" +
            """"2":{"service":"baseEntry","action":"list","ks":"{1:result:ks}","filter":{"redirectFromEntryId":"$playRef"},"responseProfile":{"type":1,"fields":"id"}},""" +
            """"3":{"service":"baseEntry","action":"getPlaybackContext","entryId":"{2:result:objects:0:id}","ks":"{1:result:ks}","contextDataParams":{"objectType":"KalturaContextDataParams","flavorTags":"all"}},""" +
            """"apiVersion":"3.3.0","format":1,"ks":"","clientTag":"html5:v0.56.1","partnerId":$PARTNER_ID}"""
        val text = http.postJson("https://cdnapisec.kaltura.com/api_v3/service/multirequest", body, SITE_HEADERS) ?: return null
        val sources = runCatching { JSONArray(text).optJSONObject(2)?.optJSONArray("sources") }.getOrNull().objects()
        val url = sources.firstOrNull { it.str("format") == "applehttp" }?.str("url") ?: return null
        return IlVodPlayback(url, PLAY_HEADERS)
    }

    private fun listAssets(filter: String, pageSize: Int = 100, maxPages: Int = 10): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (page in 1..maxPages) {
            val token = session() ?: break
            val body = """{"filter":$filter,"pager":{"objectType":"KalturaFilterPager","pageIndex":$page,"pageSize":$pageSize},$OTT_TAIL,"ks":${JSONObject.quote(token)}}"""
            val result = ott("asset/action/list", body) ?: break
            val objects = result.optJSONArray("objects").objects()
            if (objects.isEmpty()) break
            out += objects
            val total = result.optInt("totalCount", 0)
            if (out.size >= total || objects.size < pageSize) break
        }
        return out
    }

    @Synchronized
    private fun session(): String? {
        val now = System.currentTimeMillis() / 1000
        ks?.takeIf { ksExpirySec - 120 > now }?.let { return it }
        val result = ott(
            "ottuser/action/anonymousLogin",
            """{"format":1,"partnerId":$OTT_PARTNER,"udid":"${UUID.randomUUID()}"}"""
        ) ?: return null
        val token = result.str("ks") ?: return null
        ks = token
        ksExpirySec = result.optLong("expiry", now + 6 * 3600)
        return token
    }

    private fun ott(action: String, body: String): JSONObject? {
        val text = http.postJson(OTT_BASE + action, body, SITE_HEADERS) ?: return null
        val result = runCatching { JSONObject(text).optJSONObject("result") }.getOrNull() ?: return null
        if (result.has("error")) {
            ks = null
            return null
        }
        return result
    }

    private fun meta(asset: JSONObject, name: String): String? {
        val value = asset.optJSONObject("metas")?.optJSONObject(name)?.opt("value") ?: return null
        return value.toString().trim().takeIf { it.isNotEmpty() && it != "null" }
    }

    private fun metaInt(asset: JSONObject, name: String): Int? = meta(asset, name)?.toDoubleOrNull()?.toInt()
    private fun metaLong(asset: JSONObject, name: String): Long? = meta(asset, name)?.toDoubleOrNull()?.toLong()

    private fun image(asset: JSONObject, type: String, width: Int, height: Int): String? =
        asset.optJSONArray("images").objects().firstOrNull { it.str("imageTypeName") == type }?.str("url")
            ?.let { kalturaSized(it, width, height) }

    companion object {
        private const val OTT_BASE = "https://5031.frp1.ott.kaltura.com/api_v3/service/"
        private const val OTT_PARTNER = 5031
        private const val OTT_TAIL = """"format":1,"clientTag":"ReshetWebSite","apiVersion":"6.1.0.28839","language":"heb""""
        private const val PARTNER_ID = 2748741
        private const val ALL_SHOWS_CHANNEL = 363538
        private const val TYPE_SERIES = 1259
        private const val TYPE_EPISODE = 1268
        private val ENTRY_ID = Regex("""^\d_[0-9a-zA-Z]+$""")
        private val SITE_HEADERS = mapOf(
            "Referer" to "https://13tv.co.il/",
            "Origin" to "https://13tv.co.il"
        )
        private val PLAY_HEADERS = mapOf(
            "User-Agent" to IlVodHttp.BROWSER_UA,
            "Referer" to "https://13tv.co.il/"
        )

        internal fun isoDate(epochSec: Long): String {
            val format = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            format.timeZone = java.util.TimeZone.getTimeZone("Asia/Jerusalem")
            return format.format(java.util.Date(epochSec * 1000))
        }
    }
}

/** Kaltura answers a 120x90 thumbnail when the address names no size. */
internal fun kalturaSized(url: String, width: Int, height: Int): String =
    if ("/GetImage/" !in url || "/width/" in url) url
    else "${url.trimEnd('/')}/width/$width/height/$height/quality/75"
