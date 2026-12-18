@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.tv.R
import com.nuvio.tv.shonti.launcher.ShontiLauncher
import com.nuvio.tv.shonti.launcher.phonesetup.HomePhoneSetup
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * ShontiNuvio: "ShontiNuvio as the home screen" on the Shonti settings page. Written for someone who barely uses the
 * TV: one switch, then numbered steps with a button that opens the right TV screen, and a check mark when it works.
 */
internal fun LazyListScope.shontiLauncherSettingsItems() {
    item(key = "shonti_launcher") {
        ShontiLauncherSettings()
    }
}

@Composable
private fun ShontiLauncherSettings() {
    val context = LocalContext.current
    // Read everything again whenever the user comes back from a TV settings screen.
    var refresh by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val enabled by ShontiLauncher.enabledFlow(context).collectAsState()
    val operational by ShontiLauncher.operational.collectAsState()
    val isOn = enabled == true
    val nativeHome = remember(refresh, isOn) { ShontiLauncher.isDefaultHome(context) }
    val serviceOn = remember(refresh, isOn, operational) { ShontiLauncher.isServiceEnabled(context) }
    val homeWorks = isOn && (nativeHome || (serviceOn && operational))
    val competing = remember(refresh, isOn) { if (isOn) ShontiLauncher.competingLaunchers(context) else emptyList() }
    val roleRequest = remember(refresh, isOn) { if (isOn && !nativeHome) ShontiLauncher.createHomeRoleRequest(context) else null }
    val restricted = remember(refresh, isOn) { isOn && !nativeHome && ShontiLauncher.isRestrictedByInstallSource(context) }
    val hasInstaller = remember(refresh, restricted) { restricted && ShontiLauncher.installerPackage(context) != null }
    val canSetUpFromPhone = remember { HomePhoneSetup.available(context) }
    var phoneSetupOpen by remember { androidx.compose.runtime.mutableStateOf(false) }
    if (phoneSetupOpen) ShontiHomePhoneSetupDialog(onDismiss = { phoneSetupOpen = false; refresh++ })
    var appsRow by remember { androidx.compose.runtime.mutableStateOf(ShontiLauncher.appsRowEnabled(context)) }

    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        SettingsSectionLabel(
            text = stringResource(R.string.shonti_launcher_section),
            description = stringResource(R.string.shonti_launcher_section_description)
        )
        SettingsToggleRow(
            title = stringResource(R.string.shonti_launcher_toggle),
            subtitle = stringResource(
                if (isOn) R.string.shonti_launcher_toggle_on else R.string.shonti_launcher_toggle_off
            ),
            checked = isOn,
            onToggle = {
                ShontiLauncher.setEnabled(context, !isOn)
                refresh++
            }
        )
        if (isOn) {
            if (!homeWorks && canSetUpFromPhone) {
                SettingsActionRow(
                    title = stringResource(R.string.shonti_phone_setup_title),
                    subtitle = stringResource(R.string.shonti_phone_setup_row_hint),
                    onClick = { phoneSetupOpen = true }
                )
            }
            if (homeWorks) {
                SettingsNote(text = stringResource(R.string.shonti_launcher_status_ok))
            } else if (restricted && !serviceOn) {
                // The TV will not let the switch turn on (installed from a file once): say so instead of steps
                // that cannot work, and send the user to the installer to remove and install again.
                SettingsNote(
                    text = stringResource(R.string.shonti_launcher_restricted),
                    tone = SettingsNoteTone.Warning
                )
                if (hasInstaller) {
                    SettingsActionRow(
                        title = stringResource(R.string.shonti_launcher_open_installer),
                        subtitle = stringResource(R.string.shonti_launcher_open_installer_hint),
                        onClick = { ShontiLauncher.openInstaller(context) }
                    )
                } else {
                    SettingsNote(text = stringResource(R.string.shonti_launcher_get_installer))
                }
                SettingsActionRow(
                    title = stringResource(R.string.shonti_launcher_open_accessibility),
                    subtitle = stringResource(R.string.shonti_launcher_open_accessibility_hint),
                    onClick = { ShontiLauncher.openAccessibilitySettings(context) }
                )
                SettingsNote(text = stringResource(R.string.shonti_launcher_blocked_help))
            } else {
                SettingsNote(
                    text = stringResource(R.string.shonti_launcher_steps),
                    tone = SettingsNoteTone.Warning
                )
                SettingsActionRow(
                    title = stringResource(R.string.shonti_launcher_open_accessibility),
                    subtitle = stringResource(R.string.shonti_launcher_open_accessibility_hint),
                    onClick = { ShontiLauncher.openAccessibilitySettings(context) }
                )
                if (serviceOn && !operational) {
                    SettingsNote(
                        text = stringResource(R.string.shonti_launcher_service_not_running),
                        tone = SettingsNoteTone.Warning
                    )
                }
                SettingsNote(text = stringResource(R.string.shonti_launcher_blocked_help))
                if (roleRequest != null) {
                    SettingsActionRow(
                        title = stringResource(R.string.shonti_launcher_choose_home_app),
                        subtitle = stringResource(R.string.shonti_launcher_choose_home_app_hint),
                        onClick = {
                            runCatching {
                                context.startActivity(roleRequest.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    )
                }
            }
            if (competing.isNotEmpty()) {
                SettingsNote(
                    text = stringResource(R.string.shonti_launcher_competing, competing.joinToString(", ")),
                    tone = SettingsNoteTone.Warning
                )
                SettingsActionRow(
                    title = stringResource(R.string.shonti_launcher_open_accessibility_other),
                    subtitle = null,
                    onClick = { ShontiLauncher.openAccessibilitySettings(context) }
                )
            }
            SettingsToggleRow(
                title = stringResource(R.string.shonti_launcher_apps_row_toggle),
                subtitle = stringResource(R.string.shonti_launcher_apps_row_toggle_hint),
                checked = appsRow,
                onToggle = {
                    appsRow = !appsRow
                    ShontiLauncher.setAppsRowEnabled(context, appsRow)
                }
            )
            SettingsNote(text = stringResource(R.string.shonti_launcher_how_it_works))
        }
    }
}
