package com.nuvio.tv.livetv.sports

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * ShontiNuvio: the Israeli leagues (football's Premier League, basketball's Winner League) from 365Scores, given to
 * the Sports page in ESPN's shape like the other [OtherFeeds]. ESPN's own Israeli table stopped in 2024.
 * A league's path is "365/<competition id>".
 *
 * 365Scores has no official public interface. Its day lists ignore the competition asked for and return every game
 * in the world, so a league is read from its own lists instead: "current" (about a week each way, live scores
 * included), then "results" and "fixtures" page by page for days further off.
 */
internal object Sports365Feed {
    const val PREFIX = "365/"

    private const val HOST = "https://webws.365scores.com"
    private const val BASE = "$HOST/web/"
    /** Israel's lists, in Israeli time, with English names (what guide matching and TV listings use). */
    private const val COMMON = "appTypeId=5&timezoneName=Asia/Jerusalem&userCountryId=6&langId=1"
    private const val DAY = 86_400_000L
    /** "current" is trusted this many days each way; it reaches a little further. */
    private const val NEAR_DAYS = 3
    /** One round of page requests asks for three days one after another: they share one answer. */
    private const val LIVE_KEEP_MS = 15_000L
    private const val LIST_KEEP_MS = 30 * 60_000L
    /** The most pages (two rounds of games each) read either way. */
    private const val MAX_PAGES = 6

    private const val SCHEDULED = 2
    private const val LIVE = 3
    private const val ENDED = 4
    private const val FOOTBALL = 1
    private const val GOAL_EVENT = 1

    private val OFF = Regex("postpon|cancel|canc\\.|abandon|suspend", RegexOption.IGNORE_CASE)
    private val EASTERN: TimeZone = TimeZone.getTimeZone("America/New_York")

    private val kept = SportsFeedCache()

    fun handles(path: String?): Boolean = path?.startsWith(PREFIX) == true

    private fun competition(path: String) = path.removePrefix(PREFIX)

    /** The games of [span] ("yyyyMMdd" to "yyyyMMdd", US Eastern days like every other feed here). */
    fun events(path: String, span: Pair<String, String>, get: (String) -> String, now: Long = System.currentTimeMillis()): List<JSONObject> {
        val comp = competition(path)
        val games = LinkedHashMap<Long, JSONObject>()
        fun add(list: List<JSONObject>) = list.forEach { g -> games[g.optLong("id")] = g }
        if (span.first < dayKey(now - NEAR_DAYS * DAY)) add(pages("results", "competitions=$comp", "previousPage", get) { dayKey(it) < span.first })
        if (span.second > dayKey(now + NEAR_DAYS * DAY)) add(pages("fixtures", "competitions=$comp", "nextPage", get) { dayKey(it) > span.second })
        // Last, so a game's live score wins over a list kept for longer.
        if (span.second >= dayKey(now - NEAR_DAYS * DAY) && span.first <= dayKey(now + NEAR_DAYS * DAY)) add(current(comp, get))
        return games.values
            .filter { it.optInt("competitionId").toString() == comp }
            .mapNotNull { event(it) }
            .filter { dayKey(startOf(it.optString("date")) ?: 0L) in span.first..span.second }
    }

    /** A team's games in the league, from a few weeks back to a couple of months ahead. */
    fun teamEvents(path: String, teamId: String, get: (String) -> String): List<JSONObject> {
        val comp = competition(path)
        val games = LinkedHashMap<Long, JSONObject>()
        for (list in listOf("results", "fixtures")) {
            val url = "${BASE}games/$list/?$COMMON&competitors=$teamId"
            val root = kept.getOrLoad(url, LIST_KEEP_MS) { JSONObject(get(url)) }
            root.objects("games").forEach { games[it.optLong("id")] = it }
        }
        return games.values.filter { it.optInt("competitionId").toString() == comp }.mapNotNull { event(it) }
    }

    private fun current(comp: String, get: (String) -> String): List<JSONObject> {
        val url = "${BASE}games/current/?$COMMON&competitions=$comp"
        return kept.getOrLoad(url, LIVE_KEEP_MS) { JSONObject(get(url)) }.objects("games")
    }

    /** "results" (newest first) or "fixtures" (soonest first), page after page until [past] the days wanted. */
    private fun pages(list: String, query: String, next: String, get: (String) -> String, past: (Long) -> Boolean): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var url: String? = "${BASE}games/$list/?$COMMON&$query"
        var read = 0
        while (url != null && read < MAX_PAGES) {
            val page = url
            val root = kept.getOrLoad(page, LIST_KEEP_MS) { JSONObject(get(page)) }
            read++
            val games = root.objects("games")
            if (games.isEmpty()) break
            out += games
            if (games.any { g -> startOf(g.optString("startTime"))?.let(past) == true }) break
            url = root.optJSONObject("paging")?.text(next)?.let { if (it.startsWith("http")) it else HOST + it }
        }
        return out
    }

    // ------------------------------------------------------------------ one game

    /** 365Scores' game -> ESPN's event, or null when it has no start time or no two teams. */
    fun event(g: JSONObject): JSONObject? {
        val id = g.optLong("id").takeIf { it > 0 } ?: return null
        val start = startOf(g.optString("startTime")) ?: return null
        val football = g.optInt("sportId") == FOOTBALL
        val group = g.optInt("statusGroup")
        val text = g.text("statusText").orEmpty()
        val off = OFF.containsMatchIn(text)
        val state = when {
            off -> "pre"
            group == LIVE -> "in"
            group == ENDED -> "post"
            else -> "pre"
        }
        val clock = g.text("gameTimeDisplay")
        val short = g.text("shortStatusText") ?: text
        val detail = when (state) {
            // Football: the minute alone ("67'"), except at half-time. Basketball: the quarter and its clock.
            "in" -> if (football) clock?.takeIf { short != "HT" } ?: short else listOfNotNull(short, clock).joinToString(" · ")
            "post" -> if (football && short == "Ended") "FT" else short
            else -> ""
        }
        val type = JSONObject().put("state", state).put("name", if (off) "STATUS_POSTPONED" else "")
            .put("description", text).put("shortDetail", detail)
        val status = JSONObject().put("type", type)
        if (state == "in" && clock != null) status.put("displayClock", clock)
        val home = side(g.optJSONObject("homeCompetitor"), "home", state) ?: return null
        val away = side(g.optJSONObject("awayCompetitor"), "away", state) ?: return null
        val round = g.optInt("roundNum").takeIf { it > 0 }
        val competition = JSONObject().put("status", status).put("competitors", JSONArray().put(home).put(away))
        if (round != null) competition.put("notes", JSONArray().put(JSONObject().put("headline", "Matchday $round")))
        g.optJSONObject("venue")?.text("name")?.let { competition.put("venue", JSONObject().put("fullName", it)) }
        return JSONObject().put("id", "365-$id").put("date", isoOut(start)).put("status", status)
            .put("name", "${home.getJSONObject("team").getString("displayName")} v ${away.getJSONObject("team").getString("displayName")}")
            .put("competitions", JSONArray().put(competition))
    }

    private fun side(c: JSONObject?, homeAway: String, state: String): JSONObject? {
        val team = team(c) ?: return null
        return JSONObject().put("homeAway", homeAway).put("team", team)
            .put("score", if (state == "pre") "" else score(c?.opt("score")))
            .put("winner", c?.optBoolean("isWinner", false) == true)
    }

    /** Scores come as 2.0, and -1.0 while there is none. */
    private fun score(v: Any?): String = (v as? Number)?.toDouble()?.takeIf { it >= 0 }?.toInt()?.toString().orEmpty()

    fun team(c: JSONObject?): JSONObject? {
        val id = c?.optLong("id")?.takeIf { it > 0 } ?: return null
        val name = c.text("name") ?: return null
        return JSONObject().put("id", id.toString()).put("displayName", name).put("shortDisplayName", name)
            .put("abbreviation", c.text("symbolicName") ?: name.take(3).uppercase(Locale.ROOT))
            .put("logo", logo(id, c.optInt("imageVersion", 1)))
            .put("color", c.text("color")?.removePrefix("#"))
            .put("alternateColor", c.text("awayColor")?.removePrefix("#"))
    }

    private fun logo(id: Long, version: Int) =
        "https://imagecache.365scores.com/image/upload/f_png,w_96,h_96,c_limit,q_auto:eco,dpr_2/v$version/Competitors/$id"

    // ------------------------------------------------------------------ teams, table, game page

    private fun tableRows(path: String, get: (String) -> String): List<Pair<String, List<JSONObject>>> {
        val url = "${BASE}standings/?$COMMON&competitions=${competition(path)}"
        return kept.getOrLoad(url, LIST_KEEP_MS) { JSONObject(get(url)) }.objects("standings")
            .map { (it.text("displayName") ?: "") to it.objects("rows") }
    }

    /** The league's teams: the ones in its table. */
    fun teams(path: String, get: (String) -> String): List<JSONObject> =
        tableRows(path, get).flatMap { it.second }.mapNotNull { team(it.optJSONObject("competitor")) }.distinctBy { it.optString("id") }

    /** The league's table in the shape of ESPN's standings, or null when there is none. */
    fun standings(path: String, get: (String) -> String): String? {
        val children = JSONArray()
        for ((name, rows) in tableRows(path, get)) {
            val entries = JSONArray()
            for (r in rows) {
                val t = team(r.optJSONObject("competitor")) ?: continue
                t.put("logos", JSONArray().put(JSONObject().put("href", t.optString("logo"))))
                fun n(key: String): Int = r.optDouble(key, 0.0).takeIf { !it.isNaN() }?.toInt() ?: 0
                fun stat(stat: String, value: Int, shown: String = value.toString()) =
                    JSONObject().put("name", stat).put("value", value).put("displayValue", shown)
                val diff = n("for") - n("against")
                val draws = n("gamesEven")
                entries.put(JSONObject().put("team", t).put("stats", JSONArray()
                    .put(stat("rank", n("position")))
                    .put(stat("gamesPlayed", n("gamePlayed")))
                    .put(stat("wins", n("gamesWon")))
                    // Basketball has no draws: the name is there (it's a points table), the column isn't.
                    .put(stat("ties", draws, if (rows.all { it.optInt("gamesEven") == 0 }) "" else draws.toString()))
                    .put(stat("losses", n("gamesLost")))
                    .put(stat("pointDifferential", diff, if (diff > 0) "+$diff" else diff.toString()))
                    .put(stat("points", n("points")))))
            }
            if (entries.length() > 0) children.put(JSONObject().put("name", name).put("standings", JSONObject().put("entries", entries)))
        }
        return if (children.length() == 0) null else JSONObject().put("children", children).toString()
    }

    /** A game's page: its goals (football) and where it's played. */
    fun summary(eventId: String, get: (String) -> String): JSONObject {
        val g = JSONObject(get("${BASE}game/?$COMMON&gameId=${eventId.removePrefix("365-")}")).optJSONObject("game")
            ?: throw java.io.IOException("no such game")
        val out = JSONObject()
        g.optJSONObject("venue")?.text("name")?.let { out.put("gameInfo", JSONObject().put("venue", JSONObject().put("fullName", it))) }
        val players = g.objects("members").associate { it.optLong("id") to (it.text("name") ?: "") }
        val teams = listOfNotNull(g.optJSONObject("homeCompetitor"), g.optJSONObject("awayCompetitor"))
            .associate { it.optLong("id") to (it.text("symbolicName") ?: it.text("name").orEmpty()) }
        val goals = JSONArray()
        if (g.optInt("sportId") == FOOTBALL) for (e in g.objects("events")) {
            val type = e.optJSONObject("eventType") ?: continue
            if (type.optInt("id") != GOAL_EVENT) continue
            val scorer = players[e.optLong("playerId")]?.takeIf { it.isNotBlank() }
            val how = type.text("subTypeName")?.takeIf { it.contains("own", true) || it.contains("penalty", true) }
            goals.put(JSONObject().put("scoringPlay", true)
                .put("type", JSONObject().put("text", "Goal"))
                .put("clock", JSONObject().put("displayValue", e.text("gameTimeDisplay").orEmpty()))
                .put("team", JSONObject().put("abbreviation", teams[e.optLong("competitorId")].orEmpty()))
                .put("text", listOfNotNull(scorer ?: "Goal", how).joinToString(" · ")))
        }
        if (goals.length() > 0) out.put("keyEvents", goals)
        return out
    }

    // ------------------------------------------------------------------ small things

    private fun startOf(s: String): Long? = runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()

    private fun format(pattern: String, zone: TimeZone, ms: Long) =
        SimpleDateFormat(pattern, Locale.US).apply { timeZone = zone }.format(Date(ms))

    private fun dayKey(ms: Long): String = format("yyyyMMdd", EASTERN, ms)

    private fun isoOut(ms: Long): String = format("yyyy-MM-dd'T'HH:mm:ss'Z'", TimeZone.getTimeZone("UTC"), ms)

    private fun JSONObject.text(name: String): String? = optString(name, "").trim().takeIf { it.isNotEmpty() && it != "null" }

    private fun JSONObject.objects(name: String): List<JSONObject> {
        val a = optJSONArray(name) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }
}
