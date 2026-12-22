package com.nuvio.app.features.addons

import androidx.compose.runtime.Composable
import com.nuvio.app.core.ui.NuvioStatusModal
import io.ktor.http.Url
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.addons_install_button
import nuvio.composeapp.generated.resources.shonti_link_addon_confirm_body
import nuvio.composeapp.generated.resources.shonti_link_addon_confirm_title
import org.jetbrains.compose.resources.stringResource

/**
 * Asks before installing an add-on that a stremio:// or nuvio:// link requested. Shows only the host of the
 * manifest address: the path often holds the user's debrid key.
 */
@Composable
internal fun LinkAddonConfirmDialog(
    manifest: AddonManifest,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    NuvioStatusModal(
        title = stringResource(Res.string.shonti_link_addon_confirm_title, manifest.name),
        message = stringResource(Res.string.shonti_link_addon_confirm_body, linkAddonHost(manifest.transportUrl)),
        isVisible = true,
        confirmText = stringResource(Res.string.addons_install_button),
        dismissText = stringResource(Res.string.action_cancel),
        onConfirm = onInstall,
        onDismiss = onDismiss,
    )
}

internal fun linkAddonHost(manifestUrl: String): String =
    runCatching { Url(manifestUrl).host }.getOrNull().orEmpty()
