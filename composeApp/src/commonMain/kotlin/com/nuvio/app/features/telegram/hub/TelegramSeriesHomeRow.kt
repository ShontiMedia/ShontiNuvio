package com.nuvio.app.features.telegram.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.shonti.heEn

/**
 * ShontiNuvio: "טלגרם · הסדרות שלי" row on the Home screen (Liran's idea 2026-12-20), so series added on the TV app
 * (TelegramSeriesCloud) or in the Telegram screen show up on Home like on the TV. Tapping one opens its episodes in the
 * Telegram screen. Shown only while Telegram is connected and there is at least one series.
 */
@Composable
fun TelegramSeriesHomeRow(sectionPadding: Dp, modifier: Modifier = Modifier) {
    if (!TelegramHub.isSupported) return
    val signedIn by TelegramHub.signedIn.collectAsState(initial = TelegramHub.isSignedIn())
    val revision by TelegramHub.seriesRevision.collectAsState()
    LaunchedEffect(signedIn) { if (signedIn) TelegramSeriesCloud.requestSync() }
    val series = remember(revision) { TelegramHub.series().sortedByDescending { it.createdAtMs } }
    if (!signedIn || series.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Text(
            heEn("טלגרם · הסדרות שלי", "Telegram · My series"),
            color = MaterialTheme.nuvio.colors.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            modifier = Modifier.padding(start = sectionPadding, end = sectionPadding, bottom = 10.dp),
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = sectionPadding),
        ) {
            items(series, key = { it.id }) { def -> SeriesCard(def, onClick = { TelegramHub.requestOpenSeries(def) }) }
        }
    }
}
