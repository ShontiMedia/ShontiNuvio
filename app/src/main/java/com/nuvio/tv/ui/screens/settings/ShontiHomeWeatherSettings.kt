@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.shonti.ShontiLang
import com.nuvio.tv.shonti.heEn
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.home.ShontiHomeWeather
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** ShontiNuvio: the city whose weather Home shows beside the clock; off until one is picked. */
@Composable
internal fun ShontiHomeWeatherRow() {
    val context = LocalContext.current
    val city by remember { ShontiHomeWeather.city(context) }.collectAsState()
    var open by remember { mutableStateOf(false) }
    SettingsActionRow(
        title = stringResource(R.string.shonti_home_weather_title),
        subtitle = stringResource(R.string.shonti_home_weather_description),
        value = city?.name ?: stringResource(R.string.shonti_home_weather_off),
        onClick = { open = true },
    )
    if (open) {
        CityDialog(
            current = city,
            onPick = { ShontiHomeWeather.setCity(context, it); open = false },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun CityDialog(current: ShontiHomeWeather.City?, onPick: (ShontiHomeWeather.City?) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    // Null: nothing searched yet, the Israeli cities show.
    var found by remember { mutableStateOf<List<ShontiHomeWeather.City>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf<Job?>(null) }
    val israel = remember {
        ShontiHomeWeather.ISRAEL.map { (he, en, at) -> ShontiHomeWeather.City(heEn(he, en), at.first, at.second) }
    }

    fun runSearch() {
        keyboard?.hide()
        search?.cancel()
        failed = false
        if (query.isBlank()) { found = null; return }
        search = scope.launch {
            try {
                found = ShontiHomeWeather.search(query, if (ShontiLang.isHebrew) "he" else "en")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                found = emptyList()
                failed = true
            }
        }
    }

    NuvioDialog(onDismiss = onDismiss, title = stringResource(R.string.shonti_home_weather_title)) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        SearchField(query, onChange = { query = it }, onSearch = ::runSearch)
        val results = found
        if (results != null && results.isEmpty()) {
            Text(
                stringResource(if (failed) R.string.shonti_home_weather_failed else R.string.shonti_home_weather_none),
                style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextSecondary,
            )
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "off") {
                CityRow(stringResource(R.string.shonti_home_weather_off), current == null, Modifier.focusRequester(first)) { onPick(null) }
            }
            // A city found by a search isn't on the list: it goes on top, so the current choice always shows.
            val list = results?.takeIf { it.isNotEmpty() }
                ?: (listOfNotNull(current?.takeIf { c -> israel.none { it.isAt(c) } }) + israel)
            itemsIndexed(list) { _, city ->
                CityRow(city.name, current != null && city.isAt(current), Modifier) { onPick(city) }
            }
        }
    }
}

/** The same place, whatever language its name was saved in. */
private fun ShontiHomeWeather.City.isAt(other: ShontiHomeWeather.City) = lat == other.lat && lon == other.lon

@Composable
private fun CityRow(name: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundElevated,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
        ),
        border = fieldBorder(),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        scale = CardDefaults.scale(focusedScale = 1f),
    ) {
        Text(
            if (selected) "✓ $name" else name,
            style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextPrimary, maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, onSearch: () -> Unit) {
    val input = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = { input.requestFocus() },
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus },
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundElevated,
            focusedContainerColor = NuvioTheme.colors.BackgroundElevated,
        ),
        border = fieldBorder(),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        scale = CardDefaults.scale(focusedScale = 1f),
    ) {
        Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth().focusRequester(input).onPreviewKeyEvent {
                    // With the keyboard closed the field would keep the arrows and OK to itself.
                    val down = it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN
                    when (it.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) focusManager.moveFocus(FocusDirection.Down); true }
                        KeyEvent.KEYCODE_DPAD_UP -> { if (down) focusManager.moveFocus(FocusDirection.Up); true }
                        KeyEvent.KEYCODE_DPAD_CENTER -> { if (down) keyboard?.show(); true }
                        else -> false
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = NuvioTheme.colors.TextPrimary),
                cursorBrush = SolidColor(if (focused) NuvioTheme.colors.Primary else Color.Transparent),
                decorationBox = { field ->
                    if (value.isEmpty()) {
                        Text(
                            stringResource(R.string.shonti_home_weather_search),
                            style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextTertiary,
                        )
                    }
                    field()
                },
            )
        }
    }
}

@Composable
private fun fieldBorder() = CardDefaults.border(
    border = Border(BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border), shape = RoundedCornerShape(10.dp)),
    focusedBorder = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = RoundedCornerShape(10.dp)),
)
