package com.nuvio.app.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.features.livetv.LiveTvRepository
import com.nuvio.app.features.livetv.LiveTvUiState
import com.nuvio.app.features.livetv.liveTvGroupKey
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_group_uncategorized
import nuvio.composeapp.generated.resources.shonti_live_tv_categories_close
import nuvio.composeapp.generated.resources.shonti_live_tv_categories_description
import nuvio.composeapp.generated.resources.shonti_live_tv_categories_hide_all
import nuvio.composeapp.generated.resources.shonti_live_tv_categories_manage
import nuvio.composeapp.generated.resources.shonti_live_tv_categories_search
import nuvio.composeapp.generated.resources.shonti_live_tv_categories_show_all
import nuvio.composeapp.generated.resources.shonti_live_tv_categories_status
import nuvio.composeapp.generated.resources.shonti_live_tv_categories_title
import org.jetbrains.compose.resources.stringResource

/** One category of the loaded lists: its key ("" = uncategorised) and how many channels it has. */
private data class LiveTvCategoryCount(val key: String, val count: Int)

/**
 * Shonti: lets a viewer with a huge provider list turn off the categories they never watch. Hidden
 * categories leave the channel list, search, zapping and the guide; favourites in them stay.
 */
@Composable
internal fun ShontiLiveTvCategoriesRow(
    isTablet: Boolean,
    uiState: LiveTvUiState,
) {
    LaunchedEffect(Unit) { LiveTvRepository.ensureChannelsLoaded() }
    val horizontalPadding = if (isTablet) 20.dp else 16.dp
    val verticalPadding = if (isTablet) 16.dp else 14.dp
    var open by rememberSaveable { mutableStateOf(false) }
    val categories = remember(uiState.allChannels) {
        uiState.allChannels
            .groupingBy(::liveTvGroupKey)
            .eachCount()
            .map { (key, count) -> LiveTvCategoryCount(key, count) }
            .sortedWith(compareBy<LiveTvCategoryCount> { it.key.isEmpty() }.thenBy { it.key.lowercase() })
    }
    val shownCount = categories.count { it.key !in uiState.hiddenGroups }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(Res.string.shonti_live_tv_categories_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (categories.isNotEmpty()) {
            Text(
                text = stringResource(
                    Res.string.shonti_live_tv_categories_status,
                    shownCount,
                    categories.size,
                    uiState.channels.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedButton(
            onClick = { open = true },
            enabled = categories.isNotEmpty(),
        ) {
            Text(stringResource(Res.string.shonti_live_tv_categories_manage))
        }
    }

    if (open) {
        LiveTvCategoriesDialog(
            categories = categories,
            hidden = uiState.hiddenGroups,
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun LiveTvCategoriesDialog(
    categories: List<LiveTvCategoryCount>,
    hidden: Set<String>,
    onDismiss: () -> Unit,
) {
    val uncategorized = stringResource(Res.string.live_tv_group_uncategorized)
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(categories, query) {
        val needle = query.trim()
        if (needle.isEmpty()) {
            categories
        } else {
            categories.filter { it.key.ifEmpty { uncategorized }.contains(needle, ignoreCase = true) }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(Res.string.shonti_live_tv_categories_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(stringResource(Res.string.shonti_live_tv_categories_search)) },
                )
                // Acts on what the search shows: search "Sport", then Hide all, hides only those.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { LiveTvRepository.setGroupsHidden(filtered.map { it.key }, hidden = false) }) {
                        Text(stringResource(Res.string.shonti_live_tv_categories_show_all))
                    }
                    OutlinedButton(onClick = { LiveTvRepository.setGroupsHidden(filtered.map { it.key }, hidden = true) }) {
                        Text(stringResource(Res.string.shonti_live_tv_categories_hide_all))
                    }
                }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(filtered, key = { it.key }) { category ->
                        val visible = category.key !in hidden
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { LiveTvRepository.setGroupsHidden(listOf(category.key), hidden = visible) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = category.key.ifEmpty { uncategorized },
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = category.count.toString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Switch(
                                checked = visible,
                                onCheckedChange = { LiveTvRepository.setGroupsHidden(listOf(category.key), hidden = !it) },
                            )
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(Res.string.shonti_live_tv_categories_close))
                }
            }
        }
    }
}
