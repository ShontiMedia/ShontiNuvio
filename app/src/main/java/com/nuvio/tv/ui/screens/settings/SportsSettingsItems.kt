@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.shonti.sports.ShontiSports

/** "Sports" row: shows the Sports page in the side menu. Off by default. */
internal fun LazyListScope.sportsSettingsItems(
    onItemFocused: () -> Unit = {},
) {
    item(key = "shonti_sports_enabled") {
        val context = LocalContext.current
        val checked by ShontiSports.enabledFlow(context).collectAsStateWithLifecycle()
        ToggleSettingsItem(
            icon = Icons.Default.SportsSoccer,
            title = stringResource(R.string.shonti_sports_title),
            subtitle = stringResource(R.string.shonti_sports_setting_description),
            isChecked = checked == true,
            onCheckedChange = { ShontiSports.setEnabled(context, it) },
            onFocused = onItemFocused,
        )
    }
}
