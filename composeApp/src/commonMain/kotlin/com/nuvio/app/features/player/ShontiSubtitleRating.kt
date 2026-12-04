package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * ShontiNuvio: 👍 / 👎 on our AI Hebrew subtitle (owner request 2026-12-04, same as the TV app's ShontiSubtitleRating).
 * Shown in the subtitle panel while our AI track ("AI SUBTITLES BY SHONTI") is the chosen one; the vote goes to
 * shonti-nuvio.dev/api/public/hebsubs/rate and the owner sees the badly rated translations on /admin/subtitles.
 */
internal object ShontiSubtitleRating {
    private const val RATE_URL = "https://shonti-nuvio.dev/api/public/hebsubs/rate"
    private const val AI_LABEL = "AI SUBTITLES BY SHONTI"
    const val LABEL_UP = "👍 התרגום טוב"
    const val LABEL_DOWN = "👎 התרגום לא טוב"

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
                !ok -> "הדירוג לא נשמר, נסו שוב מאוחר יותר"
                vote > 0 -> "תודה! סימנתם שהתרגום טוב 👍"
                else -> "תודה! נבדוק את התרגום הזה 👎"
            },
            durationMillis = 3_500L,
        )
    }
}
