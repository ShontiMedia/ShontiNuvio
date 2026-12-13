package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import com.nuvio.tv.shonti.heEn

/**
 * ShontiNuvio: 👍 / 👎 on our AI Hebrew subtitle (owner request 2026-12-04). Two pseudo entries sit in the addon
 * subtitle list while our AI track ("AI SUBTITLES BY SHONTI") is the chosen one; picking one sends the vote to
 * shonti-nuvio.dev/api/public/hebsubs/rate and keeps the subtitle as it is. The owner sees the badly rated
 * translations on /admin/subtitles. One vote per home and subtitle (a second one replaces the first).
 */
internal object ShontiSubtitleRating {
    private const val UP_URL = "shonti:hebsubs-rate-up"
    private const val DOWN_URL = "shonti:hebsubs-rate-down"
    private const val RATE_URL = "https://shonti-nuvio.dev/api/public/hebsubs/rate"
    private const val AI_LABEL = "AI SUBTITLES BY SHONTI"

    /** Our AI translation, chosen right now (the label the server gives it, see alternatives.ts mainTrackLabel). */
    fun isOurAi(subtitle: Subtitle?): Boolean =
        subtitle != null && ShontiEmbeddedSubs.isShontiMainTrack(subtitle) && subtitle.label?.startsWith(AI_LABEL) == true

    /** The two entries, only while our AI track is selected. */
    fun entriesFor(selected: Subtitle?): List<Subtitle> {
        if (!isOurAi(selected)) return emptyList()
        return listOf(
            Subtitle(id = "shonti-heb-rate-up", url = UP_URL, lang = "heb", addonName = "Shonti", addonLogo = null, label = heEn("👍 התרגום טוב", "👍 Good translation")),
            Subtitle(id = "shonti-heb-rate-down", url = DOWN_URL, lang = "heb", addonName = "Shonti", addonLogo = null, label = heEn("👎 התרגום לא טוב", "👎 Bad translation")),
        )
    }

    fun isRating(subtitle: Subtitle) = subtitle.url == UP_URL || subtitle.url == DOWN_URL

    fun voteOf(subtitle: Subtitle) = if (subtitle.url == UP_URL) 1 else -1

    /** Sends the vote for [trackUrl]; true when it was stored. */
    suspend fun send(trackUrl: String, vote: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(RATE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                val body = JSONObject().put("key", trackUrl).put("vote", vote).toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode != 200) return@runCatching false
                JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optBoolean("ok", false)
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }
}

/** A 👍 / 👎 entry was picked: send it for the selected AI track and say thanks in the top line for a few seconds. */
internal fun PlayerRuntimeController.rateShontiSubtitle(entry: Subtitle) {
    val selected = _uiState.value.selectedAddonSubtitle
    if (!ShontiSubtitleRating.isOurAi(selected)) return
    val vote = ShontiSubtitleRating.voteOf(entry)
    scope.launch {
        val ok = ShontiSubtitleRating.send(selected!!.url, vote)
        val line = when {
            !ok -> heEn("הדירוג לא נשמר, נסו שוב מאוחר יותר", "Rating not saved, try again later")
            vote > 0 -> heEn("תודה! סימנתם שהתרגום טוב 👍", "Thanks! You marked this translation as good 👍")
            else -> heEn("תודה! נבדוק את התרגום הזה 👎", "Thanks! We'll check this translation 👎")
        }
        ShontiEmbeddedSubs.statusLine.value = line
        delay(3_500)
        if (ShontiEmbeddedSubs.statusLine.value == line) ShontiEmbeddedSubs.statusLine.value = null
    }
}
