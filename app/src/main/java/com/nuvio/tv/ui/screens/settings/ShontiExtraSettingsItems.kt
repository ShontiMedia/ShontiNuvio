@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.shonti.ShontiBuildEntryPoint
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

/**
 * ShontiNuvio: the rest of the Shonti page. Anime on/off (swaps Shonti Data + Anime for plain Shonti Data), the viewer's
 * own Gemini key for our AI subtitles (QR, like the site, sharing opt-in), and autoplay of the first source.
 */
internal fun LazyListScope.shontiExtraSettingsItems() {
    item(key = "shonti_rewind_after_pause") {
        val context = LocalContext.current
        var on by remember { mutableStateOf(com.nuvio.tv.shonti.ShontiResumeRewind.isEnabled(context)) }
        SettingsToggleRow(
            title = com.nuvio.tv.shonti.heEn("חזרה אחורה אחרי השהיה", "Rewind after a pause"),
            subtitle = com.nuvio.tv.shonti.heEn(
                "אחרי השהיה של חצי דקה ומעלה, ההפעלה חוזרת 5 שניות אחורה כדי לא לפספס משפט",
                "After a pause of half a minute or more, play goes back 5 seconds so you don't miss a line"
            ),
            checked = on,
            onToggle = {
                on = !on
                com.nuvio.tv.shonti.ShontiResumeRewind.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_anime") {
        val context = LocalContext.current
        val service = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
        }
        val scope = rememberCoroutineScope()
        var anime by remember { mutableStateOf(service.animeEnabled) }
        var busy by remember { mutableStateOf(false) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_anime_title),
            subtitle = stringResource(if (busy) R.string.shonti_debrid_qr_loading else R.string.shonti_anime_description),
            checked = anime,
            enabled = !busy,
            onToggle = {
                val next = !anime
                anime = next
                busy = true
                scope.launch {
                    service.setAnimeEnabled(next)
                    busy = false
                }
            },
        )
    }
    item(key = "shonti_meta_lang") {
        val context = LocalContext.current
        val service = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
        }
        val scope = rememberCoroutineScope()
        var english by remember { mutableStateOf(service.metaLanguage == "en") }
        var busy by remember { mutableStateOf(false) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_meta_english_title),
            subtitle = stringResource(if (busy) R.string.shonti_debrid_qr_loading else R.string.shonti_meta_english_description),
            checked = english,
            enabled = !busy,
            onToggle = {
                val next = !english
                english = next
                busy = true
                scope.launch {
                    service.setMetaLanguage(if (next) "en" else "he")
                    busy = false
                }
            },
        )
    }
    item(key = "shonti_catalog_he") {
        val context = LocalContext.current
        var on by remember { mutableStateOf(com.nuvio.tv.shonti.ShontiCatalogTranslator.isEnabled(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_catalog_he_title),
            subtitle = stringResource(R.string.shonti_catalog_he_description),
            checked = on,
            onToggle = {
                on = !on
                com.nuvio.tv.shonti.ShontiCatalogTranslator.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_send_log") {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var value by remember { mutableStateOf<String?>(null) }
        val sending = stringResource(R.string.shonti_send_log_sending)
        SettingsActionRow(
            title = stringResource(R.string.shonti_send_log_title),
            subtitle = stringResource(R.string.shonti_send_log_description),
            value = value,
            enabled = !busy,
            onClick = {
                busy = true
                value = sending
                scope.launch {
                    value = when (val r = com.nuvio.tv.shonti.ShontiSendLog.send(context)) {
                        is com.nuvio.tv.shonti.ShontiSendLog.Result.Sent ->
                            context.getString(R.string.shonti_send_log_code, r.code)
                        is com.nuvio.tv.shonti.ShontiSendLog.Result.Failed ->
                            context.getString(R.string.shonti_send_log_failed)
                    }
                    busy = false
                }
            },
        )
    }
    item(key = "shonti_gemini") {
        val context = LocalContext.current
        val service = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
        }
        val scope = rememberCoroutineScope()
        var linked by remember { mutableStateOf(service.subsToken != null) }
        var showQr by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            NavigationSettingsItem(
                icon = Icons.Default.Subtitles,
                title = stringResource(R.string.shonti_gemini_title),
                subtitle = stringResource(if (linked) R.string.shonti_gemini_status_on else R.string.shonti_gemini_status_off),
                onClick = { showQr = true },
            )
            if (linked) {
                NavigationSettingsItem(
                    icon = Icons.Default.LinkOff,
                    title = stringResource(R.string.shonti_gemini_disconnect_title),
                    subtitle = stringResource(R.string.shonti_gemini_disconnect_description),
                    onClick = {
                        scope.launch {
                            service.setSubsToken(null)
                            linked = false
                        }
                    },
                )
            }
        }
        if (showQr) {
            ShontiDebridQrDialog(
                service = service,
                onConnected = { linked = true },
                onDismiss = { showQr = false },
                gemini = true,
            )
        }
    }
    item(key = "shonti_share_all_profiles") {
        // One switch so the Gemini key and debrid linked on this TV work in every profile (owner 2026-12-08), off by default.
        val context = LocalContext.current
        val service = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
        }
        val scope = rememberCoroutineScope()
        var on by remember { mutableStateOf(service.shareAllProfiles) }
        var busy by remember { mutableStateOf(false) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_share_profiles_title),
            subtitle = stringResource(if (busy) R.string.shonti_debrid_qr_loading else R.string.shonti_share_profiles_description),
            checked = on,
            enabled = !busy,
            onToggle = {
                val next = !on
                on = next
                busy = true
                scope.launch {
                    service.setShareAllProfiles(next)
                    busy = false
                }
            },
        )
    }
    item(key = "shonti_live_subs") {
        // Live TV AI subtitles (owner 2026-12-04): off by default, only with the viewer's own Gemini key.
        val context = LocalContext.current
        val linked = remember { com.nuvio.tv.ui.screens.player.ShontiLiveSubs.token(context) != null }
        var on by remember { mutableStateOf(com.nuvio.tv.ui.screens.player.ShontiLiveSubs.isEnabled(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_live_subs_title),
            subtitle = stringResource(if (linked || on) R.string.shonti_live_subs_description else R.string.shonti_live_subs_need_key_setting),
            checked = on,
            enabled = linked || on,
            onToggle = {
                on = !on
                com.nuvio.tv.ui.screens.player.ShontiLiveSubs.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_live_dub") {
        // Live TV AI dubbing (owner 2026-12-18): off by default, own Gemini key only, kept free (stops at the quota,
        // daily cap of minutes).
        val context = LocalContext.current
        val linked = remember { com.nuvio.tv.ui.screens.player.ShontiLiveSubs.token(context) != null }
        var on by remember { mutableStateOf(com.nuvio.tv.ui.screens.player.ShontiLiveDub.isEnabled(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_live_dub_title),
            subtitle = if (linked || on) {
                stringResource(R.string.shonti_live_dub_description, com.nuvio.tv.ui.screens.player.ShontiLiveDub.DAILY_MINUTES)
            } else {
                stringResource(R.string.shonti_live_subs_need_key_setting)
            },
            expandSubtitleOnFocus = true,
            checked = on,
            enabled = linked || on,
            onToggle = {
                on = !on
                com.nuvio.tv.ui.screens.player.ShontiLiveDub.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_live_dub_voice") {
        // Who speaks the dub (owner 2026-12-25, more voices after a user's feedback 12-26); each press moves to the next.
        val context = LocalContext.current
        val linked = remember { com.nuvio.tv.ui.screens.player.ShontiLiveSubs.token(context) != null }
        var voice by remember { mutableStateOf(com.nuvio.tv.ui.screens.player.ShontiLiveDub.voice(context)) }
        val voices = com.nuvio.tv.ui.screens.player.ShontiLiveDub.Voices.entries
        SettingsActionRow(
            title = stringResource(R.string.shonti_live_dub_voice_title),
            subtitle = stringResource(R.string.shonti_live_dub_voice_description),
            value = stringResource(
                when (voice) {
                    com.nuvio.tv.ui.screens.player.ShontiLiveDub.Voices.Default -> R.string.shonti_live_dub_voice_default
                    com.nuvio.tv.ui.screens.player.ShontiLiveDub.Voices.YoungWoman -> R.string.shonti_live_dub_voice_young_woman
                    com.nuvio.tv.ui.screens.player.ShontiLiveDub.Voices.Man -> R.string.shonti_live_dub_voice_man
                    com.nuvio.tv.ui.screens.player.ShontiLiveDub.Voices.Speaker -> R.string.shonti_live_dub_voice_speaker
                }
            ),
            enabled = linked || voice != com.nuvio.tv.ui.screens.player.ShontiLiveDub.Voices.Default,
            onClick = {
                voice = voices[(voice.ordinal + 1) % voices.size]
                com.nuvio.tv.ui.screens.player.ShontiLiveDub.setVoice(context, voice)
            },
        )
    }
    item(key = "shonti_live_dub_sync_picture") {
        // Holds the picture back so the dub lands closer to the speech (user idea, owner 2026-12-25), off by default.
        val context = LocalContext.current
        val linked = remember { com.nuvio.tv.ui.screens.player.ShontiLiveSubs.token(context) != null }
        var on by remember { mutableStateOf(com.nuvio.tv.ui.screens.player.ShontiLiveDub.isSyncPicture(context)) }
        var seconds by remember { mutableStateOf(com.nuvio.tv.ui.screens.player.ShontiLiveDub.syncTrim(context)) }
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            SettingsToggleRow(
                title = stringResource(R.string.shonti_live_dub_sync_title),
                subtitle = stringResource(R.string.shonti_live_dub_sync_description),
                expandSubtitleOnFocus = true,
                checked = on,
                enabled = linked || on,
                onToggle = {
                    on = !on
                    com.nuvio.tv.ui.screens.player.ShontiLiveDub.setSyncPicture(context, on)
                },
            )
            if (linked || on) {
                SliderSettingsItem(
                    title = stringResource(R.string.shonti_live_dub_sync_trim_title),
                    subtitle = stringResource(R.string.shonti_live_dub_sync_trim_description),
                    value = seconds,
                    valueText = if (seconds == 0) stringResource(R.string.shonti_live_dub_sync_trim_none) else stringResource(R.string.shonti_live_dub_sync_trim_value, "\u200E%+d".format(seconds)),
                    minValue = com.nuvio.tv.ui.screens.player.ShontiLiveDub.SYNC_TRIM_MIN,
                    maxValue = com.nuvio.tv.ui.screens.player.ShontiLiveDub.SYNC_TRIM_MAX,
                    step = 1,
                    onValueChange = {
                        seconds = it
                        com.nuvio.tv.ui.screens.player.ShontiLiveDub.setSyncTrim(context, it)
                    },
                )
            }
        }
    }
    item(key = "shonti_home_clock") {
        // The time in the top corner of Home (idea from Nuvio Cha1m), on by default; applies when Home opens again.
        val context = LocalContext.current
        var on by remember { mutableStateOf(com.nuvio.tv.ui.screens.home.ShontiHomeClock.isEnabled(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_home_clock_title),
            subtitle = stringResource(R.string.shonti_home_clock_description),
            checked = on,
            onToggle = {
                on = !on
                com.nuvio.tv.ui.screens.home.ShontiHomeClock.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_live_now_row") {
        // Home's "Live now" row (idea from FusionTv), on by default.
        val context = LocalContext.current
        val on by remember { com.nuvio.tv.reshaped.livetv.LiveNowStore.enabled(context) }.collectAsState()
        SettingsToggleRow(
            title = stringResource(R.string.shonti_live_now_setting_title),
            subtitle = stringResource(R.string.shonti_live_now_setting_description),
            checked = on,
            onToggle = { com.nuvio.tv.reshaped.livetv.LiveNowStore.setEnabled(context, !on) },
        )
    }
    item(key = "shonti_home_top_card") {
        // Home's top corner: the music playing now, or a followed team's score (idea from NuvioTVLauncher).
        val context = LocalContext.current
        val on by remember { com.nuvio.tv.ui.screens.home.ShontiHomeCard.enabled(context) }.collectAsState()
        SettingsToggleRow(
            title = stringResource(R.string.shonti_home_card_title),
            subtitle = stringResource(R.string.shonti_home_card_description),
            checked = on,
            onToggle = { com.nuvio.tv.ui.screens.home.ShontiHomeCard.setEnabled(context, !on) },
        )
    }
    item(key = "shonti_home_weather") { ShontiHomeWeatherRow() }
    item(key = "shonti_cinema_mode") {
        // "מצב קולנוע" (idea from Eclipse TV): the focused Home title full screen when the remote is left alone.
        val context = LocalContext.current
        val seconds by remember { com.nuvio.tv.ui.screens.home.ShontiCinemaMode.read(context); com.nuvio.tv.ui.screens.home.ShontiCinemaMode.seconds }
            .collectAsState()
        SettingsActionRow(
            title = stringResource(R.string.shonti_cinema_mode_title),
            subtitle = stringResource(R.string.shonti_cinema_mode_description),
            value = if (seconds <= 0) stringResource(R.string.shonti_cinema_mode_off)
            else stringResource(R.string.shonti_cinema_mode_seconds, seconds),
            onClick = { com.nuvio.tv.ui.screens.home.ShontiCinemaMode.next(context) },
        )
    }
    item(key = "shonti_folder_carousel") {
        // Folder rows on Home as a carousel (idea from Eclipse TV), off by default.
        val context = LocalContext.current
        var on by remember { mutableStateOf(com.nuvio.tv.shonti.ShontiFolderCarousel.isEnabled(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_folder_carousel_title),
            subtitle = stringResource(R.string.shonti_folder_carousel_description),
            checked = on,
            onToggle = {
                on = !on
                com.nuvio.tv.shonti.ShontiFolderCarousel.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_wiki_cast_photos") {
        // Wikipedia photos for cast/crew without a TMDB picture (idea from Eclipse TV), on by default.
        val context = LocalContext.current
        var on by remember { mutableStateOf(com.nuvio.tv.shonti.ShontiCastPortrait.isEnabled(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_wiki_cast_title),
            subtitle = stringResource(R.string.shonti_wiki_cast_description),
            checked = on,
            onToggle = {
                on = !on
                com.nuvio.tv.shonti.ShontiCastPortrait.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_hebrew_first") {
        // Sources with Hebrew subtitles/dubbing first inside each add-on (idea from Nuvio Cha1m), on by default.
        val context = LocalContext.current
        var on by remember { mutableStateOf(com.nuvio.tv.shonti.ShontiHebrewBadge.isHebrewFirst(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_hebrew_first_title),
            subtitle = stringResource(R.string.shonti_hebrew_first_description),
            checked = on,
            onToggle = {
                on = !on
                com.nuvio.tv.shonti.ShontiHebrewBadge.setHebrewFirst(context, on)
            },
        )
    }
    item(key = "shonti_encrypted_dns") {
        // Encrypted DNS (Cloudflare DoH), on by default: goes around ISP/router DNS blocks. Off = the system DNS.
        val on by com.nuvio.tv.core.network.ShontiDns.encrypted.collectAsState()
        val reachable by com.nuvio.tv.core.network.ShontiDns.reachable.collectAsState()
        SettingsToggleRow(
            title = stringResource(R.string.shonti_dns_title),
            subtitle = stringResource(
                if (on && !reachable) R.string.shonti_dns_unreachable else R.string.shonti_dns_description,
            ),
            checked = on,
            onToggle = { com.nuvio.tv.core.network.ShontiDns.setEncrypted(!on) },
        )
    }
    item(key = "shonti_autoplay") {
        val context = LocalContext.current
        val store = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiSettingsEntryPoint::class.java).playerSettingsDataStore()
        }
        val scope = rememberCoroutineScope()
        val settings by store.playerSettings.collectAsState(initial = null)
        val on = settings?.streamAutoPlayMode == StreamAutoPlayMode.FIRST_STREAM
        SettingsToggleRow(
            title = stringResource(R.string.shonti_autoplay_title),
            subtitle = stringResource(R.string.shonti_autoplay_description),
            checked = on,
            enabled = settings != null,
            onToggle = {
                scope.launch {
                    store.setStreamAutoPlayMode(if (on) StreamAutoPlayMode.MANUAL else StreamAutoPlayMode.FIRST_STREAM)
                }
            },
        )
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
internal interface ShontiSettingsEntryPoint {
    fun playerSettingsDataStore(): PlayerSettingsDataStore
}
