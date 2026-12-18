@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.shonti.device.ShontiDeviceCaps
import com.nuvio.tv.shonti.device.ShontiDeviceCaps.Audio
import com.nuvio.tv.shonti.device.ShontiDeviceCaps.Level
import com.nuvio.tv.shonti.device.ShontiDeviceFilter
import com.nuvio.tv.shonti.device.ShontiFormatTest
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ShontiNuvio (owner 2026-12-12, after ARVIO V2.5): "Video and audio support" dialog with a format test,
 * and the "smart filter by device" switch, on the Shonti settings page.
 */
internal fun LazyListScope.shontiDeviceSupportItems() {
    item(key = "shonti_device_filter") {
        val context = LocalContext.current
        var on by remember { mutableStateOf(ShontiDeviceFilter.isEnabled(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_device_filter_title),
            subtitle = stringResource(R.string.shonti_device_filter_description),
            checked = on,
            onToggle = {
                on = !on
                ShontiDeviceFilter.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_max_quality_first") {
        val context = LocalContext.current
        var on by remember { mutableStateOf(com.nuvio.tv.shonti.ShontiMaxQuality.isEnabled(context)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_max_quality_title),
            subtitle = stringResource(R.string.shonti_max_quality_description),
            checked = on,
            onToggle = {
                on = !on
                com.nuvio.tv.shonti.ShontiMaxQuality.setEnabled(context, on)
            },
        )
    }
    item(key = "shonti_source_sort_bar") {
        // Shonti (owner 2026-12-18, after AsafNuvio): the sort and filter bar on the sources page, per profile.
        val context = LocalContext.current
        val profileId = remember {
            runCatching {
                dagger.hilt.android.EntryPointAccessors.fromApplication(
                    context.applicationContext, com.nuvio.tv.shonti.ShontiBuildEntryPoint::class.java
                ).shontiBuildService().activeProfileIdNow()
            }.getOrDefault(1)
        }
        var on by remember { mutableStateOf(com.nuvio.tv.shonti.ShontiSourceView.isEnabled(context, profileId)) }
        SettingsToggleRow(
            title = stringResource(R.string.shonti_sources_setting),
            subtitle = stringResource(R.string.shonti_sources_setting_sub),
            checked = on,
            onToggle = {
                on = !on
                com.nuvio.tv.shonti.ShontiSourceView.setEnabled(context, profileId, on)
            },
        )
    }
    item(key = "shonti_device_support") {
        var show by remember { mutableStateOf(false) }
        SettingsActionRow(
            leadingIcon = Icons.Default.HighQuality,
            title = stringResource(R.string.shonti_device_support_title),
            subtitle = stringResource(R.string.shonti_device_support_description),
            onClick = { show = true },
        )
        if (show) DeviceSupportDialog(onDismiss = { show = false })
    }
}

private enum class Pill { GOOD, INFO, WARN, BAD, NEUTRAL }

private data class SupportRow(val title: String, val note: String?, val label: String, val pill: Pill, val test: ShontiFormatTest.Outcome? = null)

@Composable
private fun DeviceSupportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var revision by remember { mutableStateOf(0) }
    var testing by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val caps by produceState<ShontiDeviceCaps.Caps?>(null, revision) {
        value = withContext(Dispatchers.Default) { runCatching { ShontiDeviceCaps.refresh(context) }.getOrNull() }
    }
    val tests = remember(revision) { ShontiFormatTest.savedResults(context) }
    val closeFocus = remember { FocusRequester() }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.shonti_device_support_title),
        subtitle = stringResource(R.string.shonti_device_support_note),
        width = 720.dp,
    ) {
        val c = caps
        if (c == null) {
            Text(stringResource(R.string.shonti_device_status_measuring), color = NuvioTheme.colors.TextSecondary)
        } else {
            val sections = buildSections(c, tests)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false), // never pushes the buttons off a 1080p screen
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                sections.forEach { (header, rows) ->
                    item(key = "h_$header") {
                        Text(
                            text = header,
                            style = MaterialTheme.typography.labelMedium,
                            color = NuvioTheme.colors.TextSecondary,
                            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                        )
                    }
                    rows.forEachIndexed { i, row ->
                        item(key = "r_${header}_$i") { SupportRowView(row) }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val t = testing
            Button(
                onClick = {
                    if (testing != null) return@Button
                    testing = 0 to ShontiFormatTest.CLIPS.map { it.second }.distinct().size
                    scope.launch {
                        runCatching { ShontiFormatTest.runAll(context) { done, total -> testing = done to total } }
                        testing = null
                        revision++
                    }
                },
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary,
                ),
            ) {
                Text(
                    if (t == null) stringResource(R.string.shonti_device_support_run_test)
                    else stringResource(R.string.shonti_device_support_testing, t.first, t.second)
                )
            }
            Button(
                onClick = onDismiss,
                modifier = Modifier.focusRequester(closeFocus),
                colors = ButtonDefaults.colors(containerColor = Color.White, contentColor = Color.Black),
            ) { Text(stringResource(R.string.shonti_device_support_close)) }
        }
        LaunchedEffect(Unit) { runCatching { closeFocus.requestFocus() } }
    }
}

@Composable
private fun SupportRowView(row: SupportRow) {
    Surface(
        onClick = {},
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = NuvioTheme.colors.BackgroundCard,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextPrimary)
                row.note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextSecondary)
                }
                row.test?.let {
                    Text(
                        text = stringResource(
                            if (it == ShontiFormatTest.Outcome.PASSED) R.string.shonti_device_support_test_passed
                            else R.string.shonti_device_support_test_failed
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (it == ShontiFormatTest.Outcome.PASSED) Color(0xFF4ADE80) else Color(0xFFF87171),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            PillView(row.label, row.pill)
        }
    }
}

@Composable
private fun PillView(text: String, pill: Pill) {
    val (bg, fg) = when (pill) {
        Pill.GOOD -> Color(0xFF14532D) to Color(0xFF86EFAC)
        Pill.INFO -> Color(0xFF1E3A5F) to Color(0xFF93C5FD)
        Pill.WARN -> Color(0xFF5C3B0A) to Color(0xFFFCD34D)
        Pill.BAD -> Color(0xFF5B1717) to Color(0xFFFCA5A5)
        Pill.NEUTRAL -> Color(0xFF2A2A2A) to Color(0xFFBDBDBD)
    }
    Box(
        modifier = Modifier.background(bg, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp),
    ) { Text("● $text", style = MaterialTheme.typography.labelSmall, color = fg) }
}

@Composable
private fun buildSections(c: ShontiDeviceCaps.Caps, tests: Map<String, ShontiFormatTest.Outcome>): List<Pair<String, List<SupportRow>>> {
    val yes = stringResource(R.string.shonti_device_support_yes)
    val no = stringResource(R.string.shonti_device_support_no)
    val unknown = stringResource(R.string.shonti_device_support_unknown)
    fun yesNo(v: Boolean) = if (v) yes to Pill.GOOD else no to Pill.BAD
    fun display(v: Boolean) = if (!c.hdrKnown) unknown to Pill.NEUTRAL else yesNo(v)

    val dvConverted = stringResource(R.string.shonti_device_support_dv_converted)
    val dvP7 = when {
        c.dvP7 -> yes to Pill.GOOD
        c.hevc10.level != Level.NONE -> dvConverted to Pill.WARN
        else -> no to Pill.BAD
    }
    val dvP8 = when {
        c.dvP8 -> yes to Pill.GOOD
        c.hevc10.level != Level.NONE -> stringResource(R.string.shonti_device_support_as_hdr10) to Pill.WARN
        else -> no to Pill.BAD
    }
    val dv = listOf(
        SupportRow(stringResource(R.string.shonti_device_support_dv_p5), stringResource(R.string.shonti_device_support_dv_p5_note), yesNo(c.dvP5).first, yesNo(c.dvP5).second),
        SupportRow(stringResource(R.string.shonti_device_support_dv_p7), stringResource(R.string.shonti_device_support_dv_p7_note), dvP7.first, dvP7.second),
        SupportRow(stringResource(R.string.shonti_device_support_dv_p8), stringResource(R.string.shonti_device_support_dv_p8_note), dvP8.first, dvP8.second),
    )
    val screen = listOf(
        "Dolby Vision" to c.displayDv, "HDR10" to c.displayHdr10, "HDR10+" to c.displayHdr10Plus, "HLG" to c.displayHlg,
    ).map { (name, v) -> display(v).let { SupportRow(name, null, it.first, it.second) } }

    val hw = stringResource(R.string.shonti_device_support_hw)
    val sw = stringResource(R.string.shonti_device_support_sw)
    @Composable
    fun video(name: String, noteRes: Int, codec: ShontiDeviceCaps.VideoCodec, key: String): SupportRow {
        val (label, pill) = when (codec.level) {
            Level.HARDWARE -> hw to Pill.GOOD
            Level.SOFTWARE -> sw to Pill.WARN
            Level.NONE -> no to Pill.BAD
        }
        // Latin "4K · 60 fps" isolated as LTR so it doesn't scramble inside the Hebrew line.
        val limit = if (codec.level == Level.NONE || codec.maxHeight <= 0) null else stringResource(
            R.string.shonti_device_support_upto,
            "\u2066" + (if (codec.uhd) "4K" else "${codec.maxHeight}p") + "\u2069",
            "\u2066${codec.maxFps} fps\u2069",
        )
        val note = listOfNotNull(stringResource(noteRes), limit).joinToString(" · ")
        return SupportRow(name, note, label, pill, tests[key])
    }
    val videoRows = listOf(
        video("H.264 (AVC)", R.string.shonti_device_support_avc_note, c.avc, "avc"),
        video("HEVC (H.265)", R.string.shonti_device_support_hevc_note, c.hevc, "hevc"),
        video("HEVC 10-bit", R.string.shonti_device_support_hevc10_note, c.hevc10, "hevc10"),
        video("AV1", R.string.shonti_device_support_av1_note, c.av1, "av1"),
    )

    val pass = stringResource(R.string.shonti_device_support_passthrough)
    val dec = stringResource(R.string.shonti_device_support_decoded)
    fun audio(name: String, note: String?, a: Audio, key: String?): SupportRow {
        val (label, pill) = when (a) {
            Audio.PASSTHROUGH -> pass to Pill.GOOD
            Audio.DECODED -> dec to Pill.INFO
            Audio.NONE -> no to Pill.BAD
        }
        return SupportRow(name, note, label, pill, key?.let { tests[it] })
    }
    val audioRows = listOf(
        audio("AAC", stringResource(R.string.shonti_device_support_aac_note), c.aac, "aac"),
        audio("Dolby Digital (AC3)", null, c.ac3, "ac3"),
        audio("Dolby Digital Plus (E-AC3)", null, c.eac3, "eac3"),
        audio("Dolby Atmos", stringResource(R.string.shonti_device_support_atmos_note), c.atmos, null),
        audio("DTS", null, c.dts, "dts"),
        audio("Dolby TrueHD", null, c.truehd, "truehd"),
    )
    return listOf(
        "DOLBY VISION" to dv,
        stringResource(R.string.shonti_device_support_screen) to screen,
        stringResource(R.string.shonti_device_support_video) to videoRows,
        stringResource(R.string.shonti_device_support_audio) to audioRows,
    )
}
