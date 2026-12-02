package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.telegram.live.TelegramLive

/**
 * ShontiNuvio: Telegram live broadcasts in Live TV (the "טלגרם לייב" group): on/off, add channels that are live
 * now by themselves, and channels kept in the list all the time. Same options as the TV app's Shonti page.
 */
@Composable
internal fun ShontiTelegramLiveItems(isTablet: Boolean) {
    if (!TelegramLive.isSupported) return
    val revision by TelegramLive.revision.collectAsState()
    var enabled by remember(revision) { mutableStateOf(TelegramLive.enabled) }
    var autoLive by remember(revision) { mutableStateOf(TelegramLive.autoLive) }
    var showPicker by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf<List<TelegramLive.Channel>?>(null) }

    LaunchedEffect(showPicker) {
        if (!showPicker) return@LaunchedEffect
        loading = true
        channels = runCatching { TelegramLive.channels() }.getOrDefault(emptyList())
        loading = false
    }

    SettingsGroup(isTablet = isTablet) {
        SettingsSwitchRow(
            title = "שידורים חיים מטלגרם בלייב TV",
            description = "ערוצי טלגרם שמשדרים עכשיו שידור חי (Live Stream) מופיעים בלייב TV תחת \"${TelegramLive.GROUP}\", עם נקודה אדומה. צריך להיות מחוברים לטלגרם. שיחות וידאו קבוצתיות לא נתמכות.",
            checked = enabled,
            isTablet = isTablet,
            onCheckedChange = { on ->
                enabled = on
                TelegramLive.enabled = on
            },
        )
        SettingsGroupDivider(isTablet = isTablet)
        SettingsSwitchRow(
            title = "להוסיף לבד ערוצים שמשדרים עכשיו",
            description = "כבוי = רק הערוצים הקבועים שבחרתם",
            checked = autoLive,
            enabled = enabled,
            isTablet = isTablet,
            onCheckedChange = { on ->
                autoLive = on
                TelegramLive.autoLive = on
            },
        )
        SettingsGroupDivider(isTablet = isTablet)
        SettingsNavigationRow(
            title = if (showPicker) "סגירת רשימת הערוצים" else "ערוצים קבועים בלייב TV",
            description = "ערוצים וקבוצות מהטלגרם שלכם שיופיעו תמיד, גם כשהם לא משדרים",
            icon = Icons.Rounded.LiveTv,
            enabled = enabled,
            isTablet = isTablet,
            onClick = { showPicker = !showPicker },
        )
        if (showPicker && enabled) {
            val list = channels.orEmpty()
            when {
                loading || channels == null -> Hint("טוען את הערוצים שלכם מטלגרם…", isTablet)
                list.isEmpty() -> Hint("לא נמצאו ערוצים. בדקו שאתם מחוברים לטלגרם (שורת \"חיבור טלגרם\" למעלה).", isTablet)
                else -> list.forEach { channel -> key(channel.chatId) {
                    var picked by remember(channel.chatId) { mutableStateOf(channel.picked) }
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsSwitchRow(
                        title = (if (channel.state == TelegramLive.State.Live) "🔴 " else "") + channel.title,
                        description = (if (channel.isChannel) "ערוץ" else "קבוצה") + " · " + stateText(channel.state),
                        checked = picked,
                        isTablet = isTablet,
                        onCheckedChange = { on ->
                            picked = on
                            TelegramLive.setPicked(channel.chatId, on)
                        },
                    )
                } }
            }
        }
    }
}

private fun stateText(state: TelegramLive.State): String = when (state) {
    TelegramLive.State.Live -> "משדר עכשיו"
    TelegramLive.State.Scheduled -> "שידור מתוכנן"
    TelegramLive.State.Unsupported -> "שיחת וידאו (לא נתמכת)"
    TelegramLive.State.Offline -> "לא משדר"
}

@Composable
private fun Hint(text: String, isTablet: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth().padding(horizontal = if (isTablet) 20.dp else 16.dp, vertical = 12.dp),
    )
}
