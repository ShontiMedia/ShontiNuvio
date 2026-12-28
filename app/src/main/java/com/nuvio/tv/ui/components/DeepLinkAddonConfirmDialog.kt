@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Asks before installing an addon that a stremio:// or nuvio:// link requested. Shows only the host of the
 * manifest URL: the path often holds the user's debrid key. [addonName] is null when the addon was not read yet.
 * Focus starts on Cancel, so a stray OK press installs nothing.
 */
@Composable
fun DeepLinkAddonConfirmDialog(
    addonName: String?,
    manifestUrl: String,
    onInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val cancelFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { cancelFocusRequester.requestFocus() }
    val host = manifestUrl.toHttpUrlOrNull()?.host ?: manifestUrl.substringAfter("://").substringBefore('/')

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.deeplink_addon_confirm_title, addonName ?: host),
        subtitle = stringResource(R.string.deeplink_addon_confirm_body, host)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(cancelFocusRequester),
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
            ) {
                Text(stringResource(R.string.action_cancel))
            }
            Button(
                onClick = onInstall,
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.deeplink_addon_confirm_install))
            }
        }
    }
}
