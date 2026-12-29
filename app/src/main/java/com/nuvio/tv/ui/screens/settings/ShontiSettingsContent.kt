package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme

/** ShontiNuvio: our own settings page, first in the rail: built-in build, debrid QR, Telegram. */
@Composable
internal fun ShontiSettingsContent(initialFocusRequester: FocusRequester?) {
    val listState = rememberLazyListState()
    SettingsSearchScroll(listState)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
    ) {
        item(key = "shonti_header") {
            SettingsDetailHeader(
                title = stringResource(R.string.shonti_group_title),
                subtitle = stringResource(R.string.shonti_group_description),
            )
        }
        shontiDebridSettingsItems(firstFocusRequester = initialFocusRequester)
        shontiExtraSettingsItems()
        sportsSettingsItems() // Shonti: Sports page in the side menu
        shontiMenuTabsItems() // Shonti: Sports / Telegram tabs per profile
        shontiKidsSettingsItems()
        shontiContentFilterItems() // Shonti: per-profile content filter (KE idea)
        shontiLauncherSettingsItems()
        shontiTelegramSettingsItems()
        shontiTelegramSeriesItems()
        shontiTelegramLiveItems()
        shontiStorageSettingsItems()
        shontiStorageBreakdownItems()
        shontiDeviceStatusItems()
        shontiDeviceSupportItems() // Shonti: video/audio support + smart filter by device
        shontiResetSettingsItems() // Shonti: back to Shonti recommended settings
        shontiSupportSettingsItems()
    }
}
