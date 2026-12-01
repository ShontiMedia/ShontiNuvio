@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.ui.theme.NuvioTheme

/** Where the donation QR leads: the site's support page (PayPal, monthly goal, thank-you wall). */
internal const val SHONTI_SUPPORT_URL = "https://shonti-nuvio.dev/support"

/**
 * ShontiNuvio (owner 2026-12-01): at the bottom of the Shonti page, a QR to scan with the phone that opens the
 * donations page. Focusable so the remote can scroll down to it.
 */
internal fun LazyListScope.shontiSupportSettingsItems() {
    item(key = "shonti_support") {
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        val qr = remember { QrCodeGenerator.generate(SHONTI_SUPPORT_URL, 400).asImageBitmap() }
        val shape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuvioTheme.colors.BackgroundCard, shape)
                .border(2.dp, if (focused) NuvioTheme.colors.FocusRing else Color.Transparent, shape)
                .focusable(interactionSource = interaction)
                .padding(NuvioTheme.spacing.md),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                bitmap = qr,
                contentDescription = stringResource(R.string.cd_qr_code),
                modifier = Modifier.size(140.dp).background(Color.White, RoundedCornerShape(8.dp)).padding(6.dp),
                contentScale = ContentScale.Fit,
            )
            Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                Text(
                    text = stringResource(R.string.shonti_support_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = NuvioTheme.colors.TextPrimary,
                )
                Text(
                    text = stringResource(R.string.shonti_support_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                )
                Text(
                    text = "shonti-nuvio.dev/support",
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                )
            }
        }
    }
}
