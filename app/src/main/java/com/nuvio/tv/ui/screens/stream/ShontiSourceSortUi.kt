@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.ui.screens.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.shonti.ShontiBestPick
import com.nuvio.tv.shonti.ShontiHdrBucket
import com.nuvio.tv.shonti.ShontiResBucket
import com.nuvio.tv.shonti.ShontiSort
import com.nuvio.tv.shonti.ShontiSourceFilters
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.SettingsChoiceChip
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * Shonti (owner 2026-12-18, after AsafNuvio): the bar above the add-on chips on the sources page: the sort in use,
 * the filters, and "⭐ best for this screen". Reached with Up from the chips; the first focus on the page stays on
 * the first source, as before.
 */
@Composable
internal fun ShontiSourceSortBar(
    viewModel: StreamScreenViewModel,
    onPlay: (Stream) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!viewModel.sourceView.enabled) return
    val state by viewModel.sourceView.state.collectAsState()
    val best by viewModel.bestForScreen.collectAsState()
    var dialogOpen by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
        ) {
            item(key = "sort") {
                SettingsChoiceChip(
                    label = "🔃 " + stringResource(sortLabel(state.sort)),
                    selected = state.sort != ShontiSort.BUILD_ORDER,
                    onClick = { dialogOpen = true },
                )
            }
            item(key = "filter") {
                SettingsChoiceChip(
                    label = "🎚️ " + if (state.filters.active) stringResource(R.string.shonti_sources_filter_count, state.filters.count)
                        else stringResource(R.string.shonti_sources_filter),
                    selected = state.filters.active,
                    onClick = { dialogOpen = true },
                )
            }
            best?.let { pick ->
                item(key = "best") {
                    SettingsChoiceChip(
                        label = "⭐ " + if (pick.line.isNotBlank()) stringResource(R.string.shonti_sources_best_with, pick.line)
                            else stringResource(R.string.shonti_sources_best),
                        selected = false,
                        onClick = { onPlay(pick.stream) },
                    )
                }
            }
            if (state.filters.active && state.total > 0) {
                item(key = "count") {
                    Text(
                        text = stringResource(R.string.shonti_sources_shown, state.shown, state.total),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }
        }
        val why = best?.let { bestReasons(it) }.orEmpty()
        if (why.isNotBlank()) {
            Text(
                text = stringResource(R.string.shonti_sources_best_why, why),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }

    if (dialogOpen) {
        ShontiSourceSortDialog(viewModel = viewModel, onDismiss = { dialogOpen = false })
    }
}

/** Why the star chose its link: "starts at once · full 4K for your screen · fits your speed (about 80 Mbps)". */
@Composable
private fun bestReasons(pick: ShontiBestPick): String = listOfNotNull(
    if (pick.startsAtOnce) stringResource(R.string.shonti_sources_why_at_once) else null,
    when (pick.fullScreenRes) {
        ShontiResBucket.UHD -> stringResource(R.string.shonti_sources_why_screen, "4K")
        ShontiResBucket.FHD -> stringResource(R.string.shonti_sources_why_screen, "1080p")
        else -> null
    },
    pick.speedMbps?.let { mbps ->
        stringResource(
            if (pick.fitsSpeed == true) R.string.shonti_sources_why_speed else R.string.shonti_sources_why_heavy,
            mbps,
        )
    },
).joinToString(" · ")

@Composable
private fun ShontiSourceSortDialog(viewModel: StreamScreenViewModel, onDismiss: () -> Unit) {
    val state by viewModel.sourceView.state.collectAsState()
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocusAfterFrames() }
    val f = state.filters

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.shonti_sources_dialog_title),
        width = 620.dp,
        suppressFirstKeyUp = false,
    ) {
        Box(modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm),
            ) {
                item(key = "h-sort") { Header(R.string.shonti_sources_section_sort) }
                item(key = "sorts") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShontiSort.entries.forEach { sort ->
                            SettingsChoiceChip(
                                label = stringResource(sortLabel(sort)),
                                selected = state.sort == sort,
                                onClick = { viewModel.setSourceSort(sort) },
                                modifier = if (state.sort == sort) Modifier.focusRequester(firstFocus) else Modifier,
                            )
                        }
                    }
                }
                item(key = "sort-sub") {
                    Text(
                        text = stringResource(sortDescription(state.sort)),
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary,
                        modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xs),
                    )
                }
                item(key = "h-res") { Header(R.string.shonti_sources_section_resolution) }
                item(key = "res") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShontiResBucket.entries.forEach { bucket ->
                            SettingsChoiceChip(
                                label = stringResource(resLabel(bucket)),
                                selected = bucket in f.resolutions,
                                multiSelect = true,
                                onClick = { viewModel.setSourceFilters(f.copy(resolutions = f.resolutions.toggle(bucket))) },
                            )
                        }
                    }
                }
                item(key = "h-hdr") { Header(R.string.shonti_sources_section_hdr) }
                item(key = "hdr") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ShontiHdrBucket.entries.forEach { bucket ->
                            SettingsChoiceChip(
                                label = stringResource(hdrLabel(bucket)),
                                selected = bucket in f.hdr,
                                multiSelect = true,
                                onClick = { viewModel.setSourceFilters(f.copy(hdr = f.hdr.toggle(bucket))) },
                            )
                        }
                    }
                }
                item(key = "h-size") { Header(R.string.shonti_sources_section_size) }
                item(key = "size") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf<Int?>(null) + ShontiSourceFilters.SIZE_STEPS).forEach { gb ->
                            SettingsChoiceChip(
                                label = if (gb == null) stringResource(R.string.shonti_sources_size_any)
                                    else stringResource(R.string.shonti_sources_size_under, gb),
                                selected = f.maxSizeGb == gb,
                                onClick = { viewModel.setSourceFilters(f.copy(maxSizeGb = gb)) },
                            )
                        }
                    }
                }
                item(key = "h-more") { Header(R.string.shonti_sources_section_more) }
                item(key = "cam") {
                    SettingsToggleRow(
                        title = stringResource(R.string.shonti_sources_hide_cam),
                        subtitle = stringResource(R.string.shonti_sources_hide_cam_sub),
                        checked = f.hideCam,
                        onToggle = { viewModel.setSourceFilters(f.copy(hideCam = !f.hideCam)) },
                    )
                }
                item(key = "remember") {
                    SettingsToggleRow(
                        title = stringResource(R.string.shonti_sources_remember),
                        subtitle = stringResource(R.string.shonti_sources_remember_sub),
                        checked = state.rememberForAll,
                        onToggle = { viewModel.setSourceRememberForAll(!state.rememberForAll) },
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = NuvioTheme.spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm, Alignment.End),
        ) {
            SettingsDialogActionButton(
                text = stringResource(R.string.shonti_sources_reset),
                onClick = { viewModel.resetSourceView() },
            )
            SettingsDialogActionButton(
                text = stringResource(R.string.shonti_sources_show, state.shown),
                onClick = onDismiss,
                primary = true,
            )
        }
    }
}

@Composable
private fun Header(text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.labelMedium,
        color = NuvioTheme.colors.TextSecondary,
        modifier = Modifier.padding(top = NuvioTheme.spacing.sm, start = NuvioTheme.spacing.xs, end = NuvioTheme.spacing.xs),
    )
}

private fun <T> Set<T>.toggle(item: T): Set<T> = if (item in this) this - item else this + item

private fun sortLabel(sort: ShontiSort): Int = when (sort) {
    ShontiSort.BUILD_ORDER -> R.string.shonti_sources_sort_build
    ShontiSort.BEST_MATCH -> R.string.shonti_sources_sort_match
    ShontiSort.BEST_QUALITY -> R.string.shonti_sources_sort_quality
    ShontiSort.RESOLUTION_THEN_SIZE -> R.string.shonti_sources_sort_resolution
    ShontiSort.LARGEST -> R.string.shonti_sources_sort_largest
    ShontiSort.SMALLEST -> R.string.shonti_sources_sort_smallest
}

private fun sortDescription(sort: ShontiSort): Int = when (sort) {
    ShontiSort.BUILD_ORDER -> R.string.shonti_sources_sort_build_sub
    ShontiSort.BEST_MATCH -> R.string.shonti_sources_sort_match_sub
    ShontiSort.BEST_QUALITY -> R.string.shonti_sources_sort_quality_sub
    ShontiSort.RESOLUTION_THEN_SIZE -> R.string.shonti_sources_sort_resolution_sub
    ShontiSort.LARGEST -> R.string.shonti_sources_sort_largest_sub
    ShontiSort.SMALLEST -> R.string.shonti_sources_sort_smallest_sub
}

private fun resLabel(bucket: ShontiResBucket): Int = when (bucket) {
    ShontiResBucket.UHD -> R.string.shonti_sources_res_4k
    ShontiResBucket.FHD -> R.string.shonti_sources_res_1080
    ShontiResBucket.HD_OR_LOWER -> R.string.shonti_sources_res_720
}

private fun hdrLabel(bucket: ShontiHdrBucket): Int = when (bucket) {
    ShontiHdrBucket.DV -> R.string.shonti_sources_hdr_dv
    ShontiHdrBucket.HDR -> R.string.shonti_sources_hdr_hdr
    ShontiHdrBucket.SDR -> R.string.shonti_sources_hdr_sdr
}
