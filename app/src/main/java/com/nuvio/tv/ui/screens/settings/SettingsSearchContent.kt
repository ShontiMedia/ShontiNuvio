package com.nuvio.tv.ui.screens.settings

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.theme.NuvioTheme
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The search page of the settings: a text field and the settings that match, each opening on its own row. */
@Composable
internal fun SettingsSearchContent(
    categories: List<SettingsCategory>,
    isEssentialMode: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (SettingsSearchItem) -> Unit,
    initialFocusRequester: FocusRequester?
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    val settings by produceState(emptyList<SettingsSearchItem>(), context, categories, isEssentialMode) {
        value = withContext(Dispatchers.Default) { settingsSearchItems(context, categories, isEssentialMode) }
    }
    val results = remember(settings, query) { searchSettings(settings, query) }
    LaunchedEffect(query) { listState.scrollToItem(0) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.settings_search_title),
            subtitle = stringResource(R.string.settings_search_subtitle)
        )
        InputField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = stringResource(R.string.settings_search_placeholder),
            imeAction = ImeAction.Done,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier)
                .onPreviewKeyEvent { event ->
                    // The text field would keep the key for its cursor.
                    event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown &&
                        results.isNotEmpty() && focusManager.moveFocus(FocusDirection.Down)
                }
        )
        if (results.isEmpty()) {
            if (settings.isNotEmpty() && searchKey(query).length >= SETTINGS_SEARCH_MIN_LENGTH) {
                SettingsNote(stringResource(R.string.settings_search_none))
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = NuvioTheme.spacing.xl)
                ) {
                    items(items = results) { item ->
                        SettingsActionRow(
                            title = item.title,
                            subtitle = item.path,
                            onClick = { onOpen(item) }
                        )
                    }
                }
                SettingsVerticalScrollIndicators(state = listState)
            }
        }
    }
}

private fun settingsSearchItems(
    context: Context,
    categories: List<SettingsCategory>,
    isEssentialMode: Boolean
): List<SettingsSearchItem> {
    val pageTitles = settingsSearchIndex
        .filter { it.row == null && it.section == null && it.integration == null }
        .distinctBy { it.category }
        .associate { it.category to context.getString(it.title) }
    // English names are what guides and forums use, and many TV keyboards open in English.
    val english = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) }
    )
    return visibleSettingsSearchEntries(categories, isEssentialMode).map { entry ->
        val title = context.getString(entry.title)
        val path = listOfNotNull(
            pageTitles[entry.category],
            entry.integration?.let { integrationTitle(context, it) },
            entry.section?.let { context.getString(it) },
            entry.row?.takeIf { it != entry.title }?.let { context.getString(it) }
        ).distinct().filter { it != title }
        SettingsSearchItem(
            entry = entry,
            title = title,
            path = path.joinToString(" \u2022 "),
            description = entry.description?.let { context.getString(it) }.orEmpty(),
            otherTexts = english.getString(entry.title)
        )
    }
}

private fun integrationTitle(context: Context, section: IntegrationSettingsSection): String? = when (section) {
    IntegrationSettingsSection.Hub -> null
    IntegrationSettingsSection.Debrid -> context.getString(R.string.debrid_title)
    IntegrationSettingsSection.Usenet -> context.getString(R.string.usenet_title)
    IntegrationSettingsSection.Tmdb -> "TMDB"
    IntegrationSettingsSection.MdbList -> context.getString(R.string.mdblist_title)
    IntegrationSettingsSection.AnimeSkip -> "Anime-Skip"
}

internal fun SettingsSearchItem.toHit(context: Context) = SettingsSearchHit(
    row = entry.row?.let { context.getString(it) },
    section = entry.section?.let { context.getString(it) }
)
