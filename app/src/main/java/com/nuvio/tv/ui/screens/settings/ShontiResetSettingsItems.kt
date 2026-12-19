@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.shonti.ShontiSettingsReset
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

/** ShontiNuvio: one button that puts this profile's settings back to what Shonti recommends. */
internal fun LazyListScope.shontiResetSettingsItems() {
    item(key = "shonti_reset_settings") {
        val context = LocalContext.current
        val reset = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiResetEntryPoint::class.java).shontiSettingsReset()
        }
        val scope = rememberCoroutineScope()
        var confirm by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<Boolean?>(null) }

        SettingsActionRow(
            leadingIcon = Icons.Default.RestartAlt,
            title = stringResource(R.string.shonti_reset_title),
            subtitle = stringResource(
                when {
                    busy -> R.string.shonti_reset_working
                    result == true -> R.string.shonti_reset_done
                    result == false -> R.string.shonti_reset_failed
                    else -> R.string.shonti_reset_description
                }
            ),
            onClick = { if (!busy) confirm = true },
        )

        if (confirm) {
            NuvioDialog(
                onDismiss = { confirm = false },
                title = stringResource(R.string.shonti_reset_title),
                subtitle = stringResource(R.string.shonti_reset_confirm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md, Alignment.End),
                ) {
                    Button(
                        onClick = { confirm = false },
                        colors = ButtonDefaults.colors(
                            containerColor = NuvioTheme.colors.BackgroundCard,
                            contentColor = NuvioTheme.colors.TextPrimary,
                        ),
                    ) { Text(stringResource(R.string.shonti_reset_cancel)) }
                    Button(
                        onClick = {
                            confirm = false
                            busy = true
                            scope.launch {
                                result = reset.reset()
                                busy = false
                            }
                        },
                        colors = ButtonDefaults.colors(
                            containerColor = NuvioTheme.colors.BackgroundCard,
                            contentColor = NuvioTheme.colors.TextPrimary,
                        ),
                    ) { Text(stringResource(R.string.shonti_reset_action)) }
                }
            }
        }
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
internal interface ShontiResetEntryPoint {
    fun shontiSettingsReset(): ShontiSettingsReset
}
