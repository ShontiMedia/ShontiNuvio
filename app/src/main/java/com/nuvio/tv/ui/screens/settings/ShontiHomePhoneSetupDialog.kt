@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.shonti.launcher.phonesetup.HomePhoneSetup
import com.nuvio.tv.shonti.launcher.phonesetup.TvDebugging
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.ambient.AmbientHold
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The QR code that turns the Home button on from a phone. The phone page itself is HomePhoneSetupPage. */
@Composable
internal fun ShontiHomePhoneSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var url by remember { mutableStateOf<String?>(null) }
    var noNetwork by remember { mutableStateOf(false) }
    val state by HomePhoneSetup.state.collectAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        val started = withContext(Dispatchers.IO) { HomePhoneSetup.start(context) }
        url = started
        noNetwork = started == null
        runCatching { focus.requestFocus() }
    }
    NuvioDialog(
        onDismiss = {
            // While the TV's settings are in front the phone still needs the page: only a person closing this
            // window ends it. Otherwise it ends by itself when nobody uses it.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) HomePhoneSetup.stop(context)
            onDismiss()
        },
        title = stringResource(R.string.shonti_phone_setup_title),
        subtitle = stringResource(R.string.shonti_phone_setup_dialog),
        width = 640.dp,
        usePlatformDefaultWidth = false,
    ) {
        AmbientHold()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            url?.let { address ->
                Image(
                    bitmap = remember(address) { QrCodeGenerator.generate(address, 400).asImageBitmap() },
                    contentDescription = stringResource(R.string.cd_qr_code),
                    modifier = Modifier.size(190.dp),
                    contentScale = ContentScale.Fit,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
                val message = when {
                    noNetwork -> stringResource(R.string.error_network_required)
                    state == HomePhoneSetup.State.Working -> stringResource(R.string.shonti_phone_setup_working)
                    state == HomePhoneSetup.State.Done -> stringResource(R.string.shonti_launcher_status_ok)
                    else -> stringResource(R.string.shonti_phone_setup_dialog_steps)
                }
                Text(text = message, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextPrimary)
                if (!noNetwork && state != HomePhoneSetup.State.Done) {
                    SettingsDialogActionButton(
                        text = stringResource(R.string.shonti_phone_setup_open_tv),
                        onClick = { TvDebugging.openTvSettings(context) },
                        primary = true,
                        modifier = Modifier.focusRequester(focus),
                    )
                }
            }
        }
    }
}
