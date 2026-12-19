package com.nuvio.tv.shonti

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.reshaped.livetv.LiveTvPillButton
import com.nuvio.tv.ui.reshaped.livetv.LiveTvTextField
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.MutableStateFlow

/** What the long-press menu asked to hide: id and name. */
data class ShontiHideTarget(val id: String, val name: String)

object ShontiContentFilterUi {
    val hideTarget = MutableStateFlow<ShontiHideTarget?>(null)
    /** Profile whose filter dialog is open (from settings). */
    val editProfile = MutableStateFlow<Int?>(null)
}

@Composable
private fun rememberBuildService(): ShontiBuildService? {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java)
                .shontiBuildService()
        }.getOrNull()
    }
}

/** Long-press poster line, main profile only: "Hide from profiles…". */
@Composable
fun ShontiPosterHideAction(id: String, name: String, onCloseMenu: () -> Unit) {
    val service = rememberBuildService() ?: return
    val activeId by service.activeProfileIdFlow.collectAsState()
    if (activeId != 1 || service.allProfiles().size < 2) return
    Button(
        onClick = {
            ShontiContentFilterUi.hideTarget.value = ShontiHideTarget(id, name)
            onCloseMenu()
        },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary)
    ) { Text(heEn("🙈 הסתר מפרופילים…", "🙈 Hide from profiles…")) }
}

/** Place once near the root: the "hide from profiles" picker and the per-profile filter editor. */
@Composable
fun ShontiContentFilterHost() {
    val target by ShontiContentFilterUi.hideTarget.collectAsState()
    val editing by ShontiContentFilterUi.editProfile.collectAsState()
    val service = rememberBuildService() ?: return
    LaunchedEffect(Unit) { ShontiContentFilter.init(service.appContext()) }
    target?.let { HideFromProfilesDialog(service, it) { ShontiContentFilterUi.hideTarget.value = null } }
    editing?.let { profileId -> FilterEditorDialog(service, profileId) { ShontiContentFilterUi.editProfile.value = null } }
}

@Composable
private fun HideFromProfilesDialog(service: ShontiBuildService, target: ShontiHideTarget, onDismiss: () -> Unit) {
    val version by ShontiContentFilter.version.collectAsState()
    val profiles = remember { service.allProfiles().filter { it.id != 1 } }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    NuvioDialog(
        onDismiss = onDismiss,
        title = heEn("הסתר את ${target.name}", "Hide ${target.name}"),
        subtitle = heEn("✓ = מוסתר בפרופיל הזה. לחיצה מסתירה או מחזירה.", "✓ = hidden in that profile. Press to hide or show."),
        width = 560.dp,
        usePlatformDefaultWidth = false,
    ) {
        profiles.forEachIndexed { index, profile ->
            val hidden = remember(version) { target.id in ShontiContentFilter.hiddenTitles(profile.id) }
            LiveTvPillButton(
                text = if (hidden) "✓ ${profile.name}" else profile.name,
                onClick = { ShontiContentFilter.setHidden(profile.id, target.id, target.name, !hidden) },
                modifier = if (index == 0) Modifier.fillMaxWidth().focusRequester(first) else Modifier.fillMaxWidth(),
            )
        }
        LiveTvPillButton(text = heEn("סיום", "Done"), onClick = onDismiss)
    }
}

@Composable
private fun FilterEditorDialog(service: ShontiBuildService, profileId: Int, onDismiss: () -> Unit) {
    val version by ShontiContentFilter.version.collectAsState()
    val name = remember(profileId) { service.allProfiles().firstOrNull { it.id == profileId }?.name.orEmpty() }
    var words by remember(profileId) { mutableStateOf(ShontiContentFilter.blockedWords(profileId).joinToString(", ")) }
    val first = remember { FocusRequester() }
    LaunchedEffect(profileId) { runCatching { first.requestFocus() } }
    NuvioDialog(
        onDismiss = {
            ShontiContentFilter.setBlockedWords(profileId, words)
            onDismiss()
        },
        title = heEn("סינון תוכן: $name", "Content filter: $name"),
        subtitle = heEn(
            "כותר שהשם, התקציר או הז'אנר שלו תואם מסנן מסומן לא יופיע בפרופיל הזה (בית, חיפוש, תיקיות).",
            "A title whose name, description or genre hits a checked filter won't show in this profile (Home, Search, folders)."
        ),
        width = 640.dp,
        usePlatformDefaultWidth = false,
    ) {
        LazyColumn(modifier = Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Text(
                    text = heEn("מילים חסומות משלך (מופרדות בפסיק)", "Your own blocked words (comma separated)"),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                )
                LiveTvTextField(
                    value = words,
                    onValueChange = { words = it },
                    placeholder = heEn("למשל: זומבי, מלחמה", "e.g. zombie, war"),
                    keyboardType = KeyboardType.Text,
                    modifier = Modifier.fillMaxWidth().focusRequester(first),
                )
            }
            items(ShontiContentFilter.packs, key = { it.id }) { pack ->
                val on = remember(version) { pack.id in ShontiContentFilter.enabledPacks(profileId) }
                LiveTvPillButton(
                    text = (if (on) "✓ " else "") + heEn(pack.he, pack.en),
                    onClick = { ShontiContentFilter.setPack(profileId, pack.id, !on) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val hidden = ShontiContentFilter.hiddenTitles(profileId)
            if (hidden.isNotEmpty()) {
                item {
                    Text(
                        text = heEn("כותרים שהוסתרו ידנית (לחיצה מחזירה)", "Titles hidden by hand (press to show again)"),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary,
                    )
                }
                items(hidden.entries.toList(), key = { "h_" + it.key }) { (id, title) ->
                    LiveTvPillButton(
                        text = "🙈 $title",
                        onClick = { ShontiContentFilter.setHidden(profileId, id, title, hidden = false) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            LiveTvPillButton(
                text = heEn("שמירה", "Save"),
                onClick = {
                    ShontiContentFilter.setBlockedWords(profileId, words)
                    onDismiss()
                },
            )
        }
    }
}
