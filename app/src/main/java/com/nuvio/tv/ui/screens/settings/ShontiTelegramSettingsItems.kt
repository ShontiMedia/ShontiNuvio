@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.features.telegram.TelegramAuthState
import com.nuvio.tv.features.telegram.TelegramConfig
import com.nuvio.tv.features.telegram.TelegramRepository
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.ambient.AmbientHold
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * ShontiNuvio: the viewer links their own Telegram account (QR from the Telegram phone app), and
 * videos from their chats and channels show up as one more source in the stream list.
 * Hidden when the build has no Telegram API credentials.
 */
internal fun LazyListScope.shontiTelegramSettingsItems() {
    if (!TelegramConfig.isConfigured) return
    item(key = "shonti_telegram") {
        val authState by TelegramRepository.authState.collectAsState()
        var showDialog by remember { mutableStateOf(false) }
        val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
        val ready = authState as? TelegramAuthState.Ready

        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            NavigationSettingsItem(
                icon = Icons.AutoMirrored.Filled.Send,
                title = stringResource(R.string.shonti_telegram_title),
                subtitle = if (ready != null) {
                    stringResource(R.string.shonti_telegram_status_connected, ready.firstName)
                } else {
                    stringResource(R.string.shonti_telegram_status_off)
                },
                onClick = { if (ready == null) showDialog = true },
            )
            if (ready != null) {
                NavigationSettingsItem(
                    icon = Icons.Default.LinkOff,
                    title = stringResource(R.string.shonti_telegram_disconnect_title),
                    subtitle = stringResource(R.string.shonti_telegram_disconnect_description),
                    onClick = {
                        // The Telegram series came from this account, so they leave with it.
                        dagger.hilt.android.EntryPointAccessors
                            .fromApplication(appContext, ShontiTelegramSeriesEntryPoint::class.java)
                            .telegramSeriesManager()
                            .clear()
                        TelegramRepository.disconnect()
                    },
                )
            }
        }
        if (showDialog) {
            ShontiTelegramDialog(authState = authState, onDismiss = { showDialog = false })
        }
    }
}

@Composable
internal fun ShontiTelegramDialog(authState: TelegramAuthState, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { TelegramRepository.startAuth() }
    // TV login is by QR: as soon as TDLib asks for a phone number, ask it for a QR link instead.
    LaunchedEffect(authState) {
        if (authState is TelegramAuthState.WaitPhone) TelegramRepository.requestQrCode()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.shonti_telegram_title),
        subtitle = stringResource(R.string.shonti_telegram_qr_instruction),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (authState) {
                is TelegramAuthState.WaitQr -> {
                    AmbientHold()
                    val qr = remember(authState.link) { QrCodeGenerator.generate(authState.link, 400).asImageBitmap() }
                    Image(
                        bitmap = qr,
                        contentDescription = stringResource(R.string.cd_qr_code),
                        modifier = Modifier.size(200.dp),
                        contentScale = ContentScale.Fit,
                    )
                }
                TelegramAuthState.WaitPassword -> {
                    Text(
                        text = stringResource(R.string.shonti_telegram_password_instruction),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary,
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = { if (password.isNotEmpty()) TelegramRepository.submitPassword(password) }
                        ),
                    )
                    // On a TV the phone/remote keyboard may have no Done key, so offer a real button.
                    Button(
                        onClick = { if (password.isNotEmpty()) TelegramRepository.submitPassword(password) },
                        colors = ButtonDefaults.colors(
                            containerColor = NuvioTheme.colors.BackgroundCard,
                            contentColor = NuvioTheme.colors.TextPrimary,
                        ),
                    ) { Text(stringResource(R.string.shonti_telegram_submit)) }
                }
                is TelegramAuthState.Ready -> Text(
                    text = stringResource(R.string.shonti_telegram_status_connected, authState.firstName),
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary,
                )
                is TelegramAuthState.Error -> Text(
                    text = stringResource(R.string.shonti_telegram_failed, authState.message),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                )
                else -> Text(
                    text = stringResource(R.string.shonti_debrid_qr_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                )
            }
        }
    }
}
