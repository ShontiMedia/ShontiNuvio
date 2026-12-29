package com.nuvio.app.shonti.dub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.AudioChip
import com.nuvio.app.features.player.AudioToggleChip
import com.nuvio.app.shonti.heEn

/** The dub in the player's audio panel: download once, switch on, pick a woman's and a man's voice. */
@Composable
internal fun ShontiDubSection(state: ShontiDubState, modifier: Modifier = Modifier) {
    val enabled by ShontiDub.enabled.collectAsState()
    val woman by ShontiDub.woman.collectAsState()
    val man by ShontiDub.man.collectAsState()
    val hideSubtitles by ShontiDub.hideSubtitles.collectAsState()
    val perCharacter by ShontiDub.perCharacter.collectAsState()
    val platform = ShontiDub.platform ?: return

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = heEn("דיבוב AI לעברית (בניסיון)", "Hebrew AI dub (experimental)"),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
        )
        Note(
            heEn(
                "קול עברי מקריא את הכתוביות העבריות, מעל הקול המקורי שמונמך. הכל נעשה בטלפון, ושום קובץ שמע לא נשמר.",
                "A Hebrew voice reads the Hebrew subtitles over the lowered original. Everything runs on the phone and no audio is saved.",
            ),
        )
        when {
            state.downloading -> {
                val percent = (state.progress * 100).toInt()
                Note(
                    if (percent < 100) heEn("מוריד את הקולות: $percent%", "Downloading the voices: $percent%")
                    else heEn("בודק את מהירות הטלפון...", "Checking the phone's speed..."),
                )
                if (percent < 100) Action(heEn("ביטול", "Cancel"), platform::cancelDownload)
            }
            !state.downloaded -> {
                if (state.downloadFailed) Note(heEn("ההורדה לא הושלמה. נסו שוב, היא תמשיך מאיפה שעצרה.", "The download didn't finish. Try again and it goes on from there."))
                Action(heEn("הורדת הקולות (${state.sizeMb} MB, פעם אחת)", "Download the voices (${state.sizeMb} MB, once)"), platform::download)
            }
            state.tooSlow -> {
                Note(heEn("הטלפון הזה לא מספיק מהיר לדיבוב בזמן סרט.", "This phone isn't fast enough to dub during a film."))
                Action(heEn("מחיקת הקולות", "Delete the voices"), platform::delete)
            }
            else -> {
                // Side by side: under each other the second one falls below the panel's edge in landscape.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AudioToggleChip(
                        label = heEn("דיבוב לעברית", "Hebrew dub"),
                        checked = enabled,
                        onCheckedChange = ShontiDub::setEnabled,
                    )
                    if (enabled) {
                        AudioToggleChip(
                            label = heEn("להסתיר כתוביות", "Hide subtitles"),
                            checked = hideSubtitles,
                            onCheckedChange = ShontiDub::setHideSubtitles,
                        )
                        AudioToggleChip(
                            label = heEn("קול לכל דמות", "A voice per character"),
                            checked = perCharacter,
                            onCheckedChange = ShontiDub::setPerCharacter,
                        )
                    }
                }
                if (enabled) {
                    status(state)?.let { Note(it) }
                    Voices(if (perCharacter) heEn("הקול של האישה הראשית", "The main woman's voice") else heEn("קול לנשים", "Women's voice"), ShontiDubVoice.women, woman)
                    Voices(if (perCharacter) heEn("הקול של הגבר הראשי", "The main man's voice") else heEn("קול לגברים", "Men's voice"), ShontiDubVoice.men, man)
                }
                Action(heEn("מחיקת הקולות", "Delete the voices"), platform::delete)
            }
        }
    }
}

private fun status(state: ShontiDubState): String? = when {
    state.obstacle == ShontiDubObstacle.OTHER_PLAYER ->
        heEn("הדיבוב עובד רק בנגן ExoPlayer.", "The dub works only in the ExoPlayer engine.")
    state.obstacle == ShontiDubObstacle.NO_HEBREW_SUBTITLES ->
        heEn(
            "בחרו כתוביות בעברית מתוסף, והדיבוב יתחיל (אפשר להסתיר אותן מהמסך). כתוביות שמובנות בקובץ הסרט עוד לא נתמכות.",
            "Pick Hebrew subtitles from an add-on and the dub starts (they can be hidden). Subtitles built into the film's file aren't supported yet.",
        )
    state.activity == ShontiDubActivity.LOADING -> heEn("טוען את הקולות...", "Loading the voices...")
    state.activity == ShontiDubActivity.FAILED ->
        heEn("הדיבוב נעצר בגלל תקלה. כבו והדליקו אותו שוב.", "The dub stopped after an error. Switch it off and on again.")
    else -> null
}

/** True while the dub really reads the subtitle: when it stops or can't speak, the subtitle comes back. */
@Composable
internal fun shontiDubHidesSubtitles(): Boolean {
    val enabled by ShontiDub.enabled.collectAsState()
    val hide by ShontiDub.hideSubtitles.collectAsState()
    val state by ShontiDub.state.collectAsState()
    return enabled && hide && state.activity == ShontiDubActivity.SPEAKING && state.obstacle == ShontiDubObstacle.NONE
}

@Composable
private fun Voices(title: String, voices: List<ShontiDubVoice>, chosen: ShontiDubVoice) {
    Note(title)
    FlowRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        voices.forEach { voice ->
            AudioChip(
                label = heEn(voice.he, voice.en),
                checked = voice == chosen,
                interaction = Modifier.selectable(
                    selected = voice == chosen,
                    role = Role.RadioButton,
                    onClick = { ShontiDub.setVoice(voice) },
                ),
            )
        }
    }
}

@Composable
private fun Action(label: String, onClick: () -> Unit) =
    AudioChip(label = label, checked = false, interaction = Modifier.clickable(role = Role.Button, onClick = onClick))

@Composable
private fun Note(text: String) =
    Text(text = text, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
