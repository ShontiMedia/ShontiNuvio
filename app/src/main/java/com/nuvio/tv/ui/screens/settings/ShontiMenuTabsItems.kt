@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.shonti.ShontiMenuTabs
import com.nuvio.tv.shonti.rememberActiveProfileId

/** ShontiNuvio (owner 2026-12-08): the Sports and Telegram menu tabs, on or off for the open profile only. */
internal fun LazyListScope.shontiMenuTabsItems() {
    menuTabItem("shonti_menu_tab_sports", ShontiMenuTabs.SPORTS, R.string.shonti_menu_tab_sports_title) {
        Icons.Default.SportsSoccer
    }
    menuTabItem("shonti_menu_tab_telegram", ShontiMenuTabs.TELEGRAM, R.string.shonti_menu_tab_telegram_title) {
        Icons.AutoMirrored.Filled.Send
    }
    menuTabItem("shonti_menu_tab_music", ShontiMenuTabs.MUSIC, R.string.shonti_menu_tab_music_title) {
        Icons.Default.MusicNote
    }
}

private fun LazyListScope.menuTabItem(
    key: String,
    tab: String,
    titleRes: Int,
    icon: () -> androidx.compose.ui.graphics.vector.ImageVector,
) {
    item(key = key) {
        val context = LocalContext.current
        val profileId = rememberActiveProfileId() ?: return@item
        val hidden by ShontiMenuTabs.hiddenFlow(context).collectAsStateWithLifecycle()
        ToggleSettingsItem(
            icon = icon(),
            title = stringResource(titleRes),
            subtitle = stringResource(R.string.shonti_menu_tab_description),
            isChecked = tab !in hidden[profileId].orEmpty(),
            onCheckedChange = { ShontiMenuTabs.setShown(context, profileId, tab, it) },
        )
    }
}
