@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.ui.reshaped.netflix.NetflixBillboardSize
import com.nuvio.tv.ui.reshaped.netflix.NetflixUiPreferences

/** "Netflix-style Home" row: a purely visual Home look. Off by default. */
internal fun LazyListScope.netflixUiSettingsItems(
    onItemFocused: () -> Unit = {},
) {
    item(key = "netflix_ui_enabled") {
        val context = LocalContext.current
        NetflixUiPreferences.ensureLoaded(context)
        val checked by NetflixUiPreferences.enabled.collectAsStateWithLifecycle()

        ToggleSettingsItem(
            icon = Icons.Default.Movie,
            title = stringResource(R.string.settings_netflix_ui_title),
            subtitle = stringResource(R.string.settings_netflix_ui_description),
            isChecked = checked,
            onCheckedChange = { NetflixUiPreferences.setEnabled(context, it) },
            onFocused = onItemFocused,
        )
    }
    // ShontiNuvio: users asked to make the big top picture smaller, so it gets a size picker (Large stays default).
    item(key = "netflix_ui_billboard_size") {
        val context = LocalContext.current
        NetflixUiPreferences.ensureLoaded(context)
        val enabled by NetflixUiPreferences.enabled.collectAsStateWithLifecycle()
        val size by NetflixUiPreferences.billboardSize.collectAsStateWithLifecycle()
        var picking by remember { mutableStateOf(false) }
        val labels = linkedMapOf(
            NetflixBillboardSize.LARGE to stringResource(R.string.settings_netflix_billboard_size_large),
            NetflixBillboardSize.MEDIUM to stringResource(R.string.settings_netflix_billboard_size_medium),
            NetflixBillboardSize.SMALL to stringResource(R.string.settings_netflix_billboard_size_small),
        )
        val title = stringResource(R.string.settings_netflix_billboard_size_title)
        SettingsActionRow(
            title = title,
            subtitle = stringResource(R.string.settings_netflix_billboard_size_description),
            value = labels[size],
            onClick = { picking = true },
            onFocused = onItemFocused,
            enabled = enabled,
        )
        if (picking) {
            SettingsSingleChoiceDialog(
                title = title,
                options = labels.map { (value, label) -> SettingsPickerOption(value, label) },
                selectedValue = size,
                onOptionSelected = {
                    NetflixUiPreferences.setBillboardSize(context, it)
                    picking = false
                },
                onDismiss = { picking = false },
            )
        }
    }
}
