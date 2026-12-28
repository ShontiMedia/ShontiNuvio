package com.nuvio.tv.features.ilvod

import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder

/** Keshet 12 on mako: the VOD index, show pages and play tickets, all from www.mako.co.il. */
class KeshetVod(private val http: IlVodHttp) : IlVodProvider {
    override val id = "keshet"
    override val label = "קשת 12"

    override fun shows(): List<IlVodShow> {
        val root = page("/mako-vod-index") ?: return emptyList()
        return showsOf(root)
    }

    /** The same index with the site's own genre filter. */
    override fun genrePage(pageId: String): List<IlVodShow> =
        page("/mako-vod-index?filter=genre&vcmId=$pageId")?.let(::showsOf).orEmpty()

    private fun showsOf(root: JSONObject): List<IlVodShow> {
        return root.optJSONArray("items").objects().mapNotNull { item ->
            val path = item.str("pageUrl")?.takeIf { it.startsWith("/") } ?: return@mapNotNull null
            val title = item.str("title") ?: return@mapNotNull null
            IlVodShow(
                provider = id,
                key = keyOf(path),
                title = title,
                poster = item.str("pic"),
                background = item.str("pic")
            )
        }.distinctBy { it.key }
    }

    override fun episodes(show: IlVodShow): List<IlVodEpisode> {
        val main = page(pathOf(show.key)) ?: return emptyList()
        val seasons = main.optJSONArray("seasons").objects()
        if (seasons.isEmpty()) return seasonEpisodes(main, 1)
        val used = HashSet<Int>()
        return seasons.take(MAX_SEASONS).mapIndexedNotNull { index, season ->
            val number = SEASON_NUMBER.find(season.str("seasonTitle").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { used.add(it) }
                ?: (index + 1).also { used.add(it) }
            val data = if (season.optBoolean("current")) main else season.str("pageUrl")?.let { page(it) }
            data?.let { seasonEpisodes(it, number) }
        }.flatten()
    }

    private fun seasonEpisodes(data: JSONObject, season: Int): List<IlVodEpisode> {
        val menu = data.optJSONArray("menu").objects()
        val list = (menu.firstOrNull { it.str("id") == "allEpisodes" } ?: menu.firstOrNull { it.has("vods") })
            ?.optJSONArray("vods").objects()
            .filter { it.str("componentLayout") == null || it.str("componentLayout") == "vod" }
            .mapNotNull { vod ->
                val vcmId = vod.str("itemVcmId") ?: return@mapNotNull null
                val channelId = vod.str("channelId") ?: data.str("channelId") ?: return@mapNotNull null
                val extra = vod.str("extraInfo").orEmpty()
                val number = EPISODE_NUMBER.find(extra)?.groupValues?.get(1)?.toIntOrNull()
                    ?: EPISODE_NUMBER.find(vod.str("title").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                Raw(
                    number = number,
                    date = DATE.find(extra)?.let { m ->
                        val (d, mo, y) = m.destructured
                        "${if (y.length == 2) "20$y" else y}-${mo.padStart(2, '0')}-${d.padStart(2, '0')}"
                    },
                    title = vod.str("title").orEmpty(),
                    description = vod.str("subtitle") ?: vod.str("description").orEmpty(),
                    thumbnail = vod.optJSONArray("pics").objects().firstOrNull()?.str("picUrl"),
                    ref = "$vcmId|$channelId"
                )
            }.orEmpty()
        return numberEpisodes(list).map { (n, raw) ->
            IlVodEpisode(
                season = season,
                episode = n,
                title = raw.title,
                description = raw.description,
                thumbnail = raw.thumbnail,
                released = raw.date,
                playRef = raw.ref
            )
        }
    }

    override fun resolve(playRef: String): IlVodPlayback? {
        val vcmId = playRef.substringBefore('|')
        val channelId = playRef.substringAfter('|', "")
        if (vcmId.isBlank() || channelId.isBlank()) return null
        val playlist = http.json(
            "https://www.mako.co.il/AjaxPage?jspName=playlist.jsp&vcmid=$vcmId&videoChannelId=$channelId" +
                "&galleryChannelId=$vcmId&isGallery=false&consumer=web_html5&encryption=no",
            REFERER
        ) ?: return null
        val media = playlist.optJSONArray("media").objects()
        for (cdn in listOf("AKAMAI", "AWS")) {
            val best = media.filter { it.str("cdn").equals(cdn, ignoreCase = true) }
                .maxByOrNull { it.str("cdnLB")?.toIntOrNull() ?: 0 } ?: continue
            var url = best.str("url") ?: continue
            if (url.startsWith("//")) url = "https:$url"
            if (cdn == "AKAMAI") url = url.substringBefore('?')
            val ticket = ticket(url, cdn) ?: continue
            return IlVodPlayback(url + (if ('?' in url) "&" else "?") + ticket, PLAY_HEADERS)
        }
        return null
    }

    /** Fresh, short-lived access ticket for the file path (mako's own ticket service). */
    private fun ticket(url: String, cdn: String): String? {
        val path = runCatching { java.net.URI(url).rawPath }.getOrNull() ?: return null
        val answer = http.json(
            "https://mass.mako.co.il/ClicksStatistics/entitlementsServicesV2.jsp?et=gt&lp=" +
                URLEncoder.encode(path, "UTF-8") + "&rv=$cdn",
            REFERER
        ) ?: return null
        if (answer.str("caseId") != "1") return null
        val raw = answer.optJSONArray("tickets").objects().firstOrNull()?.str("ticket") ?: return null
        return URLDecoder.decode(raw, "UTF-8")
    }

    /** mako answers JSON for any page with platform=responsive. */
    private fun page(path: String): JSONObject? {
        val url = "https://www.mako.co.il$path" + (if ('?' in path) "&" else "?") + "platform=responsive"
        return http.json(url, REFERER + ("Accept" to "application/json"))
    }

    private data class Raw(
        val number: Int?,
        val date: String?,
        val title: String,
        val description: String,
        val thumbnail: String?,
        val ref: String
    )

    /** Numbers from "פרק N" when the site gives them, else by air order (the site lists newest first). */
    private fun numberEpisodes(list: List<Raw>): List<Pair<Int, Raw>> {
        val numbered = list.count { it.number != null }
        if (numbered >= list.size / 2 && numbered > 0) {
            val seen = HashSet<Int>()
            var next = (list.mapNotNull { it.number }.maxOrNull() ?: 0) + 1
            return list.map { raw ->
                val n = raw.number?.takeIf { seen.add(it) } ?: next++.also { seen.add(it) }
                n to raw
            }.sortedBy { it.first }
        }
        val ordered = if (list.mapNotNull { it.date }.size == list.size) list.sortedBy { it.date } else list.reversed()
        return ordered.mapIndexed { index, raw -> (index + 1) to raw }
    }

    companion object {
        private const val MAX_SEASONS = 40
        private val REFERER = mapOf("Referer" to "https://www.mako.co.il/")
        private val PLAY_HEADERS = mapOf(
            "User-Agent" to IlVodHttp.BROWSER_UA,
            "Referer" to "https://www.mako.co.il/"
        )
        private val SEASON_NUMBER = Regex("""עונה\s*(\d+)""")
        private val EPISODE_NUMBER = Regex("""פרק\s*(\d+)""")
        private val DATE = Regex("""(\d{1,2})\.(\d{1,2})\.(\d{2,4})""")

        fun keyOf(path: String) = path.trim('/').replace('/', '~')
        fun pathOf(key: String) = "/" + key.replace('~', '/')
    }
}
