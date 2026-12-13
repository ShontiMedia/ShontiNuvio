package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.nuvio.app.shonti.heEn

/**
 * ShontiNuvio: 👍 / 👎 on our AI Hebrew subtitle (owner request 2026-12-04, same as the TV app's ShontiSubtitleRating).
 * Shown in the subtitle panel while our AI track ("AI SUBTITLES BY SHONTI") is the chosen one; the vote goes to
 * shonti-nuvio.dev/api/public/hebsubs/rate and the owner sees the badly rated translations on /admin/subtitles.
 */
internal object ShontiSubtitleRating {
    private const val RATE_URL = "https://shonti-nuvio.dev/api/public/hebsubs/rate"
    private const val AI_LABEL = "AI SUBTITLES BY SHONTI"
    val LABEL_UP: String get() = heEn("👍 התרגום טוב", "👍 Good translation")
    val LABEL_DOWN: String get() = heEn("👎 התרגום לא טוב", "👎 Bad translation")

    fun isOurAi(subtitle: AddonSubtitle?): Boolean {
        if (subtitle == null || !ShontiEmbeddedSubs.isShontiMainTrack(subtitle)) return false
        return listOfNotNull(subtitle.label, subtitle.display, subtitle.title).any { it.startsWith(AI_LABEL) }
    }

    /** Sends the vote for the selected track and says thanks (or that it failed) in a toast. */
    suspend fun rate(subtitle: AddonSubtitle, vote: Int) {
        val ok = runCatching {
            val body = buildJsonObject {
                put("key", subtitle.url)
                put("vote", vote)
            }.toString()
            val r = httpRequestRaw(
                method = "POST",
                url = RATE_URL,
                headers = mapOf("Content-Type" to "application/json"),
                body = body,
            )
            r.status == 200 && Json.parseToJsonElement(r.body).jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true
        }.getOrDefault(false)
        NuvioToastController.show(
            when {
                !ok -> heEn("הדירוג לא נשמר, נסו שוב מאוחר יותר", "Rating not saved, try again later")
                vote > 0 -> heEn("תודה! סימנתם שהתרגום טוב 👍", "Thanks! You marked this translation as good 👍")
                else -> heEn("תודה! נבדוק את התרגום הזה 👎", "Thanks! We'll check this translation 👎")
            },
            durationMillis = 3_500L,
        )
    }
}
