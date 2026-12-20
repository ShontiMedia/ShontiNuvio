@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.shonti.ShontiAccountInstaller
import com.nuvio.tv.shonti.ShontiAccountInstallerEntryPoint
import com.nuvio.tv.shonti.ShontiBuildEntryPoint
import com.nuvio.tv.shonti.ShontiBuildService
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.ambient.AmbientHold
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ShontiNuvio: the debrid track of the built-in build. A QR opens shonti-nuvio.dev/tv on the phone, the viewer
 * pastes a debrid key there, and the app swaps Shonti Free for their own debrid instance. Free is the default.
 */
internal fun LazyListScope.shontiDebridSettingsItems(firstFocusRequester: androidx.compose.ui.focus.FocusRequester? = null) {
    item(key = "shonti_install_account") {
        val context = LocalContext.current
        val installer = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiAccountInstallerEntryPoint::class.java).shontiAccountInstaller()
        }
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var report by remember { mutableStateOf<ShontiAccountInstaller.Report?>(null) }
        SettingsActionRow(
            leadingIcon = Icons.Default.CloudUpload,
            title = stringResource(R.string.shonti_install_account_title),
            subtitle = stringResource(if (busy) R.string.shonti_install_account_busy else R.string.shonti_install_account_description),
            modifier = if (firstFocusRequester != null) Modifier.focusRequester(firstFocusRequester) else Modifier,
            onClick = {
                if (busy) return@SettingsActionRow
                busy = true
                scope.launch {
                    report = runCatching { installer.installToAccount() }.getOrNull()
                        ?: ShontiAccountInstaller.Report(false, null, null, "error", false, false, false)
                    busy = false
                }
            },
        )
        report?.let { r -> ShontiInstallReportDialog(r, onDismiss = { report = null }) }
    }
    item(key = "shonti_build_status") {
        val context = LocalContext.current
        val service = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
        }
        val scope = rememberCoroutineScope()
        var status by remember { mutableStateOf(service.lastStatus) }
        var busy by remember { mutableStateOf(false) }
        val subtitle = when {
            busy -> stringResource(R.string.shonti_debrid_qr_loading)
            status == null -> stringResource(R.string.shonti_build_status_none)
            status == "account" -> stringResource(R.string.shonti_build_status_account)
            status!!.startsWith("ok:") -> stringResource(
                R.string.shonti_build_status_ok,
                status!!.split(':').getOrNull(2).orEmpty()
            )
            else -> stringResource(R.string.shonti_build_status_error, status!!.removePrefix("error:"))
        }
        SettingsActionRow(
            leadingIcon = Icons.Default.Refresh,
            title = stringResource(R.string.shonti_build_title),
            subtitle = subtitle,
            onClick = {
                if (busy) return@SettingsActionRow
                busy = true
                scope.launch {
                    // Signed out it refreshes the built-in build; in an account with add-ons of its own it updates
                    // Shonti's add-ons and folders there and puts them first (ShontiBuildService.updateAccount).
                    runCatching { service.updateAccount() }
                    status = service.lastStatus
                    busy = false
                }
            },
        )
    }
    item(key = "shonti_debrid_connect") {
        val context = LocalContext.current
        val service = remember {
            EntryPointAccessors.fromApplication(context.applicationContext, ShontiBuildEntryPoint::class.java).shontiBuildService()
        }
        val scope = rememberCoroutineScope()
        var connected by remember { mutableStateOf(service.debridManifestUrl != null) }
        var showQr by remember { mutableStateOf(false) }
        var showSignup by remember { mutableStateOf(false) }

        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            NavigationSettingsItem(
                icon = Icons.Default.QrCode2,
                title = stringResource(R.string.shonti_debrid_connect_title),
                subtitle = stringResource(
                    // Signed in too (owner 2026-12-08): linking puts the debrid track into the account.
                    when {
                        connected -> R.string.shonti_debrid_status_connected
                        else -> R.string.shonti_debrid_status_free
                    }
                ),
                onClick = { showQr = true },
            )
            if (!connected) {
                // No debrid yet: a QR to TorBox sign-up through the project's referral link (owner 2026-12-20).
                NavigationSettingsItem(
                    icon = Icons.Default.PersonAdd,
                    title = stringResource(R.string.shonti_torbox_signup_title),
                    subtitle = stringResource(R.string.shonti_torbox_signup_description),
                    onClick = { showSignup = true },
                )
            }
            if (connected) {
                NavigationSettingsItem(
                    icon = Icons.Default.LinkOff,
                    title = stringResource(R.string.shonti_debrid_disconnect_title),
                    subtitle = stringResource(R.string.shonti_debrid_disconnect_description),
                    onClick = {
                        scope.launch {
                            service.setDebridManifestUrl(null)
                            connected = false
                        }
                    },
                )
            }
        }
        if (showQr) {
            ShontiDebridQrDialog(
                service = service,
                onConnected = { connected = true },
                onDismiss = { showQr = false },
            )
        }
        if (showSignup) {
            ShontiTorBoxSignupDialog(onDismiss = { showSignup = false })
        }
    }
}

/** The project's TorBox referral sign-up link (same as the site's TORBOX_REFERRAL_URL in src/lib/addons.ts). */
internal const val SHONTI_TORBOX_REFERRAL_URL =
    "https://torbox.app/subscription?referral=ca943e03-8c27-4792-9d77-c1a50533400b"

/** A QR the viewer scans on the phone to open TorBox sign-up through our referral link. */
@Composable
private fun ShontiTorBoxSignupDialog(onDismiss: () -> Unit) {
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.shonti_torbox_signup_title),
        subtitle = stringResource(R.string.shonti_torbox_signup_instruction),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AmbientHold()
            val qr = remember { QrCodeGenerator.generate(SHONTI_TORBOX_REFERRAL_URL, 400).asImageBitmap() }
            Image(
                bitmap = qr,
                contentDescription = stringResource(R.string.cd_qr_code),
                modifier = Modifier.size(200.dp),
                contentScale = ContentScale.Fit,
            )
            Text(
                text = "torbox.app",
                style = MaterialTheme.typography.labelSmall,
                color = NuvioTheme.colors.TextTertiary,
            )
        }
    }
}

/** What "install Shonti to your account" found on this device and did. */
@Composable
private fun ShontiInstallReportDialog(r: ShontiAccountInstaller.Report, onDismiss: () -> Unit) {
    val lines = buildList {
        add(stringResource(if (r.signedIn) R.string.shonti_install_report_account else R.string.shonti_install_report_guest))
        when {
            r.debridFrom == "qr" -> add(stringResource(R.string.shonti_install_report_debrid_linked))
            r.debridFrom == "app" -> add(stringResource(R.string.shonti_install_report_debrid_app, providerLabel(r.debridProvider)))
            r.debridProblem != null && r.debridProvider != null ->
                add(stringResource(R.string.shonti_install_report_debrid_failed, providerLabel(r.debridProvider), r.debridProblem))
            else -> add(stringResource(R.string.shonti_install_report_free))
        }
        add(stringResource(if (r.gemini) R.string.shonti_install_report_gemini_on else R.string.shonti_install_report_gemini_off))
        add(stringResource(if (r.trakt) R.string.shonti_install_report_trakt_on else R.string.shonti_install_report_trakt_off))
        add(stringResource(R.string.shonti_install_report_backup))
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(if (r.ok) R.string.shonti_install_report_done else R.string.shonti_install_report_failed),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            lines.forEach { line ->
                Text(text = line, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextPrimary)
            }
        }
    }
}

private fun providerLabel(id: String?): String = when (id) {
    "realdebrid" -> "Real-Debrid"
    "torbox" -> "TorBox"
    "premiumize" -> "Premiumize"
    else -> id.orEmpty()
}

@Composable
internal fun ShontiDebridQrDialog(
    service: ShontiBuildService,
    onConnected: () -> Unit,
    onDismiss: () -> Unit,
    gemini: Boolean = false,
) {
    var pairing by remember { mutableStateOf<ShontiBuildService.Pairing?>(null) }
    var failed by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val started = service.startPairing(gemini = gemini)
        if (started == null) {
            failed = true
            return@LaunchedEffect
        }
        pairing = started
        val deadline = System.currentTimeMillis() + started.expiresInSeconds * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(3000)
            when (val result = service.pollPairing(started)) {
                is ShontiBuildService.PairingResult.Ready -> {
                    service.setDebridManifestUrl(result.manifestUrl)
                    done = true
                    onConnected()
                    delay(2500)
                    onDismiss()
                    return@LaunchedEffect
                }
                is ShontiBuildService.PairingResult.SubsReady -> {
                    service.setSubsToken(result.token)
                    done = true
                    onConnected()
                    delay(2500)
                    onDismiss()
                    return@LaunchedEffect
                }
                ShontiBuildService.PairingResult.Expired -> break
                ShontiBuildService.PairingResult.Pending -> Unit
            }
        }
        pairing = null
        failed = true
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(if (gemini) R.string.shonti_gemini_title else R.string.shonti_debrid_connect_title),
        subtitle = stringResource(R.string.shonti_debrid_qr_instruction),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val current = pairing
            when {
                done -> Text(
                    text = stringResource(if (gemini) R.string.shonti_gemini_status_on else R.string.shonti_debrid_status_connected),
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary,
                )
                failed -> Text(
                    text = stringResource(R.string.shonti_debrid_qr_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                )
                current != null -> {
                    AmbientHold()
                    val qr = remember(current.url) { QrCodeGenerator.generate(current.url, 400).asImageBitmap() }
                    Image(
                        bitmap = qr,
                        contentDescription = stringResource(R.string.cd_qr_code),
                        modifier = Modifier.size(200.dp),
                        contentScale = ContentScale.Fit,
                    )
                    Text(
                        text = current.code,
                        style = MaterialTheme.typography.headlineSmall,
                        color = NuvioTheme.colors.TextPrimary,
                    )
                    Text(
                        text = "shonti-nuvio.dev/tv",
                        style = MaterialTheme.typography.labelSmall,
                        color = NuvioTheme.colors.TextTertiary,
                    )
                }
                else -> Text(
                    text = stringResource(R.string.shonti_debrid_qr_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                )
            }
        }
    }
}
