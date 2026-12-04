package com.nuvio.tv.ui.screens.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Shonti: release calendar for the TV app (Library > Calendar). Month grid on one side, the
 * releases of the focused day on the other. Moving the remote over a day selects it; OK on a
 * release opens the series on that episode (or the movie page).
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun ReleaseCalendarScreen(
    viewModel: ReleaseCalendarViewModel = hiltViewModel(),
    onOpenEvent: (ReleaseCalendarEvent) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val today = remember { LocalDate.now() }
    var monthKey by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    val month = remember(monthKey) { YearMonth.parse(monthKey) }
    var selectedIso by rememberSaveable { mutableStateOf(today.toString()) }
    val selectedDate = remember(selectedIso) { LocalDate.parse(selectedIso) }

    val eventsByDate = remember(uiState.events) { uiState.events.groupBy { it.date } }
    val monthEvents = remember(uiState.events, month) {
        uiState.events.filter { YearMonth.from(it.date) == month }
    }
    val dayEvents = eventsByDate[selectedDate].orEmpty()

    val dayFocusRequester = remember { FocusRequester() }
    var focusWanted by remember { mutableStateOf(true) }
    LaunchedEffect(monthKey, focusWanted) {
        if (focusWanted) {
            delay(80)
            runCatching { dayFocusRequester.requestFocus() }
            focusWanted = false
        }
    }

    fun goToMonth(target: YearMonth) {
        monthKey = target.toString()
        val firstInMonth = uiState.events.firstOrNull {
            YearMonth.from(it.date) == target && (target != YearMonth.from(today) || !it.date.isBefore(today))
        }?.date
        selectedIso = when {
            target == YearMonth.from(today) -> today
            firstInMonth != null -> firstInMonth
            else -> target.atDay(1)
        }.toString()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background)
            .padding(horizontal = 40.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header: title + month controls.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.release_calendar_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = NuvioTheme.colors.TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when {
                        uiState.isLoading && uiState.totalToCheck > 0 -> stringResource(
                            R.string.release_calendar_loading_progress,
                            uiState.checkedCount,
                            uiState.totalToCheck
                        )
                        uiState.failedCount > 0 -> stringResource(R.string.release_calendar_failed, uiState.failedCount)
                        else -> stringResource(R.string.release_calendar_subtitle)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
            CalendarHeaderButton(stringResource(R.string.release_calendar_prev)) { goToMonth(month.minusMonths(1)) }
            CalendarHeaderButton(stringResource(R.string.release_calendar_today)) {
                goToMonth(YearMonth.from(today))
                focusWanted = true
            }
            CalendarHeaderButton(stringResource(R.string.release_calendar_next)) { goToMonth(month.plusMonths(1)) }
            CalendarHeaderButton(
                text = stringResource(R.string.release_calendar_refresh),
                enabled = !uiState.isLoading,
                onClick = viewModel::refresh
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            // Month grid.
            Column(
                modifier = Modifier
                    .weight(1.05f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = monthTitle(month, locale),
                        style = MaterialTheme.typography.titleLarge,
                        color = NuvioTheme.colors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = releaseCountText(monthEvents.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = NuvioTheme.colors.TextSecondary
                    )
                }
                WeekdayHeader()
                val cells = remember(month) { monthCells(month) }
                val focusDate = when {
                    YearMonth.from(selectedDate) == month -> selectedDate
                    else -> month.atDay(1)
                }
                cells.chunked(7).forEach { week ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        week.forEach { date ->
                            if (date == null) {
                                Spacer(modifier = Modifier.weight(1f).height(DAY_CELL_HEIGHT))
                            } else {
                                DayCell(
                                    date = date,
                                    count = eventsByDate[date]?.size ?: 0,
                                    hasUpcoming = eventsByDate[date]?.any { !it.isAvailable } == true,
                                    isToday = date == today,
                                    isSelected = date == selectedDate,
                                    modifier = Modifier
                                        .weight(1f)
                                        .then(
                                            if (date == focusDate) Modifier.focusRequester(dayFocusRequester) else Modifier
                                        ),
                                    onFocused = { selectedIso = date.toString() },
                                    onClick = { selectedIso = date.toString() }
                                )
                            }
                        }
                    }
                }
            }

            // Releases of the selected day (or the whole month when the day is empty).
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = dayTitle(selectedDate, locale),
                    style = MaterialTheme.typography.titleLarge,
                    color = NuvioTheme.colors.TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                when {
                    uiState.events.isEmpty() && uiState.isLoading -> InfoText(stringResource(R.string.release_calendar_loading))
                    uiState.events.isEmpty() -> {
                        InfoText(stringResource(R.string.release_calendar_empty_title), strong = true)
                        InfoText(stringResource(R.string.release_calendar_empty_message))
                    }
                    else -> {
                        val showMonth = dayEvents.isEmpty()
                        if (showMonth) {
                            InfoText(stringResource(R.string.release_calendar_no_day))
                            if (monthEvents.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.release_calendar_this_month),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = NuvioTheme.colors.TextSecondary,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp)
                        ) {
                            items(if (showMonth) monthEvents else dayEvents, key = { it.key }) { event ->
                                EventRow(
                                    event = event,
                                    showDate = showMonth,
                                    locale = locale,
                                    onClick = { onOpenEvent(event) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val DAY_CELL_HEIGHT = 50.dp

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CalendarHeaderButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            contentColor = NuvioTheme.colors.TextPrimary
        )
    ) {
        Text(text)
    }
}

@Composable
private fun WeekdayHeader() {
    val labels = listOf(
        R.string.release_calendar_weekday_sun,
        R.string.release_calendar_weekday_mon,
        R.string.release_calendar_weekday_tue,
        R.string.release_calendar_weekday_wed,
        R.string.release_calendar_weekday_thu,
        R.string.release_calendar_weekday_fri,
        R.string.release_calendar_weekday_sat
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEach { res ->
            Text(
                text = stringResource(res),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = NuvioTheme.colors.TextTertiary,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DayCell(
    date: LocalDate,
    count: Int,
    hasUpcoming: Boolean,
    isToday: Boolean,
    isSelected: Boolean,
    modifier: Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        modifier = modifier
            .height(DAY_CELL_HEIGHT)
            .onFocusChanged { if (it.isFocused) onFocused() },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = when {
                isSelected -> NuvioTheme.colors.FocusBackground.copy(alpha = 0.55f)
                count > 0 -> NuvioTheme.colors.BackgroundCard
                else -> NuvioTheme.colors.BackgroundCard.copy(alpha = 0.4f)
            },
            focusedContainerColor = NuvioTheme.colors.FocusBackground
        ),
        border = ClickableSurfaceDefaults.border(
            border = if (isToday) {
                Border(border = BorderStroke(1.5.dp, NuvioTheme.colors.TextSecondary), shape = shape)
            } else {
                Border.None
            },
            focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)
        ),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f)
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 5.dp)) {
            Text(
                text = date.dayOfMonth.toString(),
                modifier = Modifier.align(Alignment.TopStart),
                style = MaterialTheme.typography.labelLarge,
                color = if (count > 0 || isToday) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium
            )
            if (count > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(if (hasUpcoming) Color(0xFF3B82F6) else NuvioTheme.colors.TextSecondary),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (count > 9) "9+" else count.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun EventRow(
    event: ReleaseCalendarEvent,
    showDate: Boolean,
    locale: Locale,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = CardDefaults.shape(shape),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.FocusBackground
        ),
        border = CardDefaults.border(
            border = Border(border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border), shape = shape),
            focusedBorder = Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)
        ),
        scale = CardDefaults.scale(focusedScale = 1.02f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(112.dp)
                    .height(63.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(NuvioTheme.colors.SurfaceVariant)
            ) {
                if (!event.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = event.imageUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = event.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = NuvioTheme.colors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val line = buildList {
                    if (event.season != null && event.episode != null) {
                        add(stringResource(R.string.release_calendar_episode, event.season, event.episode))
                    } else if (event.episode != null) {
                        add(stringResource(R.string.release_calendar_episode_only, event.episode))
                    } else if (!event.isEpisode) {
                        add(stringResource(R.string.release_calendar_movie))
                    }
                    event.episodeTitle?.let { add(it) }
                }.joinToString(" · ")
                if (line.isNotBlank()) {
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = NuvioTheme.colors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusChip(available = event.isAvailable)
                    if (showDate) {
                        Text(
                            text = shortDate(event.date, locale),
                            style = MaterialTheme.typography.labelSmall,
                            color = NuvioTheme.colors.TextTertiary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(available: Boolean) {
    val color = if (available) Color(0xFF22C55E) else Color(0xFF3B82F6)
    Text(
        text = stringResource(if (available) R.string.release_calendar_available else R.string.release_calendar_upcoming),
        modifier = Modifier
            .border(1.dp, color.copy(alpha = 0.7f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 1.dp),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun InfoText(text: String, strong: Boolean = false) {
    Text(
        text = text,
        style = if (strong) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
        color = if (strong) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary
    )
}

@Composable
private fun releaseCountText(count: Int): String =
    if (count == 1) stringResource(R.string.release_calendar_count_single)
    else stringResource(R.string.release_calendar_count, count)

/** Sunday-first weeks (as in Israel), 6 rows of 7. */
private fun monthCells(month: YearMonth): List<LocalDate?> {
    val first = month.atDay(1)
    val offset = first.dayOfWeek.value % 7 // Sunday = 0
    val cells = MutableList<LocalDate?>(offset) { null }
    for (day in 1..month.lengthOfMonth()) cells += month.atDay(day)
    while (cells.size % 7 != 0) cells += null
    return cells
}

private fun monthTitle(month: YearMonth, locale: Locale): String =
    "${month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)} ${month.year}"

private fun dayTitle(date: LocalDate, locale: Locale): String =
    runCatching { date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", locale)) }.getOrDefault(date.toString())

private fun shortDate(date: LocalDate, locale: Locale): String =
    runCatching { date.format(DateTimeFormatter.ofPattern("d MMMM", locale)) }.getOrDefault(date.toString())
