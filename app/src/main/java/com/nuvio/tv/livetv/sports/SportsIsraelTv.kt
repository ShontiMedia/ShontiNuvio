package com.nuvio.tv.livetv.sports

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * ShontiNuvio: which Israeli channel shows each game, from 365Scores (the channels its app lists for Israel:
 * ספורט 5, ספורט 5 Stars, ONE...). Israeli sports channels usually have no guide at all, so guide matching can't
 * find their games; this says it outright.
 *
 * The result is written in the same shape as TheSportsDB's TV listings (see [SportsTvListings.parse]) with one
 * country, [COUNTRY], so the same code finds each game's listing by its teams and start time and adds the
 * channels to the game's networks (first, ahead of ESPN's American ones). The channel names come back in
 * English, as Israeli playlists name the channels ("Sport 5 Stars", "One 2").
 *
 * 365Scores has no official public interface; when it changes or can't be reached this simply adds nothing,
 * and the last saved copy is used meanwhile.
 */
internal object SportsIsraelTv {
    const val COUNTRY = "israel"
    val COUNTRIES: Set<String> = setOf(COUNTRY)

    private const val BASE = "https://webws.365scores.com/web/"
    /** Israel's own lists (365Scores country 6), in Israeli time. */
    private const val COMMON = "appTypeId=5&timezoneName=Asia/Jerusalem&userCountryId=6"
    private const val ISRAEL_ID = 6
    private const val HOUR = 3_600_000L
    /** Football and basketball. */
    private val SPORTS = listOf(1, 2)
    private const val DAYS_AHEAD = 2
    /** Games from this long ago (still on) to this far ahead are looked up. */
    private const val FROM_MS = 3 * HOUR
    private const val UNTIL_MS = 40 * HOUR
    /** The most games looked up in one round (each is one small request). */
    private const val MAX_GAMES = 70
    /** 365Scores' "finished" group. */
    private const val ENDED = 4

    /**
     * The coming games' Israeli channels, as a TV listings file (`{"events":[{"n","t","c":{"israel":[...]}}]}`).
     * [get] reads one address (throws when it can't).
     */
    fun fetch(now: Long, get: (String) -> String): String {
        val il = TimeZone.getTimeZone("Asia/Jerusalem")
        val day = SimpleDateFormat("dd/MM/yyyy", Locale.US).apply { timeZone = il }
        val from = day.format(java.util.Date(now - FROM_MS))
        val to = day.format(java.util.Date(now + DAYS_AHEAD * 24 * HOUR))
        // Every game with Israeli channels, by its English names (which the schedules here use).
        data class Game(val id: Long, val name: String, val startMs: Long)
        val games = ArrayList<Game>()
        var listsRead = 0
        for (sport in SPORTS) {
            val raw = runCatching { get("${BASE}games/allscores/?$COMMON&langId=1&sports=$sport&startDate=$from&endDate=$to") }.getOrNull() ?: continue
            listsRead++
            val arr = JSONObject(raw).optJSONArray("games") ?: continue
            for (i in 0 until arr.length()) {
                val g = arr.optJSONObject(i) ?: continue
                if (!g.optBoolean("hasTVNetworks") || g.optInt("statusGroup") == ENDED) continue
                val start = parseTime(g.optString("startTime")) ?: continue
                if (start < now - FROM_MS || start > now + UNTIL_MS) continue
                val home = g.optJSONObject("homeCompetitor")?.optString("name")?.trim().orEmpty()
                val away = g.optJSONObject("awayCompetitor")?.optString("name")?.trim().orEmpty()
                if (home.isEmpty() || away.isEmpty()) continue
                games += Game(g.optLong("id"), "$home vs $away", start)
            }
        }
        if (listsRead == 0) throw java.io.IOException("365Scores can't be reached")
        val events = JSONArray()
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        for (g in games.sortedBy { kotlin.math.abs(it.startMs - now) }.take(MAX_GAMES)) {
            // The channels in Hebrew: the Hebrew names are the regular ones ("ספורט 5 Stars"; English gives "5 Stars").
            val raw = runCatching { get("${BASE}game/?$COMMON&langId=2&gameId=${g.id}") }.getOrNull() ?: continue
            val nets = runCatching { JSONObject(raw).optJSONObject("game")?.optJSONArray("tvNetworks") }.getOrNull() ?: continue
            val names = ArrayList<String>()
            for (i in 0 until nets.length()) {
                val n = nets.optJSONObject(i) ?: continue
                if (n.optInt("countryId", ISRAEL_ID) != ISRAEL_ID) continue
                val name = english(n.optString("name"))
                if (name.isNotEmpty() && name !in names) names += name
            }
            if (names.isEmpty()) continue
            events.put(JSONObject().put("n", g.name).put("t", iso.format(java.util.Date(g.startMs)))
                .put("c", JSONObject().put(COUNTRY, JSONArray(names))))
        }
        return JSONObject().put("events", events).toString()
    }

    /** "2026-12-08T22:00:00+02:00" -> millis. */
    private fun parseTime(s: String): Long? = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()

    /** 365Scores' names that aren't simply the Hebrew words below, as playlists name the channels. */
    private val WHOLE = mapOf(
        "5max" to "Sport 5 MAX",
        "5 max" to "Sport 5 MAX",
        "ספורט 5+ גולד" to "Sport 5 Gold",
        "ספורט 5 גולד" to "Sport 5 Gold",
        "ערוץ one" to "One",
        "וואן" to "One",
        "וואן 2" to "One 2",
    )

    /** Hebrew words in channel names, in English. */
    private val WORDS = listOf(
        "ספורט" to "Sport", "לייב" to "Live", "גולד" to "Gold", "סטארס" to "Stars", "מקס" to "MAX",
        "יורוספורט" to "Eurosport", "וואן" to "One", "כאן" to "Kan", "קשת" to "Keshet", "רשת" to "Reshet",
        "ערוץ" to "Channel",
    )

    /** "ספורט 5 לייב HD" -> "Sport 5 Live" (no quality mark). */
    fun english(raw: String): String {
        val s = raw.trim().replace(Regex("\\s+"), " ")
        if (s.isEmpty()) return s
        WHOLE[s.lowercase(Locale.ROOT)]?.let { return it }
        var out = s
        for ((he, en) in WORDS) out = out.replace(he, en)
        return out.replace(Regex("(?i)\\b[fu]?hd\\b"), " ").replace(Regex("\\s+"), " ").trim()
    }
}
