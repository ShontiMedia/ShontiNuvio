package com.nuvio.tv.ui.screens.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.sports.GameState
import com.nuvio.tv.livetv.sports.Sport
import com.nuvio.tv.livetv.sports.SportsCatalog
import com.nuvio.tv.livetv.sports.SportsEntryPoint
import com.nuvio.tv.livetv.sports.SportsEvent
import com.nuvio.tv.livetv.sports.SportsFollows
import com.nuvio.tv.livetv.sports.SportsLive
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.util.Calendar

/**
 * ShontiNuvio: which of your teams' games Home's top card shows. Adapted from NuvioTVLauncher's HomeSportsCard
 * (github.com/Br0ck25/NuvioTVLauncher, GPL-3.0).
 */

/** The card's switch (Shonti settings, on by default) and the games hidden with a held OK. */
internal object ShontiHomeCard {
    private const val PREFS = "shonti_home"
    private const val KEY_ON = "top_card"
    private const val KEY_DISMISSED = "top_card_dismissed"
    private const val KEEP_DISMISSED = 40

    private val onState = MutableStateFlow(true)
    private val dismissedState = MutableStateFlow<List<String>>(emptyList())
    @Volatile private var loaded = false

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val p = prefs(context)
            onState.value = p.getBoolean(KEY_ON, true)
            dismissedState.value = p.getString(KEY_DISMISSED, "").orEmpty().lines().filter { it.isNotBlank() }
            loaded = true
        }
    }

    fun enabled(context: Context): StateFlow<Boolean> { load(context); return onState.asStateFlow() }

    fun setEnabled(context: Context, on: Boolean) {
        load(context)
        onState.value = on
        prefs(context).edit().putBoolean(KEY_ON, on).apply()
    }

    fun dismissed(context: Context): StateFlow<List<String>> { load(context); return dismissedState.asStateFlow() }

    fun dismiss(context: Context, ev: SportsEvent) {
        load(context)
        val key = dismissKey(ev)
        val list = (dismissedState.value - key + key).takeLast(KEEP_DISMISSED)
        dismissedState.value = list
        prefs(context).edit().putString(KEY_DISMISSED, list.joinToString("\n")).apply()
    }

    /** The game in its current state, so a game hidden before it starts still shows once it's live. */
    fun dismissKey(ev: SportsEvent) = "${ev.id}:${ev.state.name}"
}

/** A game "live" for longer than this is a score saved by an earlier run, not yet refreshed. */
private const val LONGEST_GAME_MS = 6 * 3_600_000L
private const val ROTATE_MS = 9_000L

/**
 * Every live game of a followed team (newest first). Otherwise one game: the last result from yesterday or today,
 * or, once that is hidden, a game later today. Nothing further off, so the corner is clear most of the time.
 */
internal fun pickHomeGames(
    events: List<SportsEvent>,
    follows: SportsFollows,
    dismissed: Collection<String>,
    hideScores: Boolean,
    now: Long,
): List<SportsEvent> {
    if (follows.teams.isEmpty()) return emptyList()
    val mine = events.filter { ev ->
        ev.away != null && ev.home != null && (!hideScores || ev.state == GameState.PRE) &&
            ev.sides.any { follows.followsTeam(ev.leagueId, it.team.id) }
    }
    val live = mine.filter { it.state == GameState.LIVE && it.hasScore && now - it.startMs < LONGEST_GAME_MS }
        .distinctBy { it.id }.sortedByDescending { it.startMs }
    if (live.isNotEmpty()) return live
    val shown = mine.filter { ShontiHomeCard.dismissKey(it) !in dismissed }
    val tomorrow = dayStart(now, 1)
    val lastResult = shown.filter { it.state == GameState.POST && it.hasScore && it.startMs >= dayStart(now, -1) && it.startMs < tomorrow }
        .maxByOrNull { it.startMs }
    val laterToday = shown.filter { it.state == GameState.PRE && it.hasTime && it.startMs > now - 15 * 60_000L && it.startMs < tomorrow }
        .minByOrNull { it.startMs }
    // An old result gives way once today's game is near.
    val soon = laterToday?.takeIf { it.startMs - now < 3 * 3_600_000L }
    return listOfNotNull(soon ?: lastResult ?: laterToday)
}

/** Midnight (local time) [days] from the day of [now]. */
private fun dayStart(now: Long, days: Int): Long = Calendar.getInstance().apply {
    timeInMillis = now
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, days)
}.timeInMillis

/** A score that just moved on a live game: whose, and what it was. */
internal class HomeGoal(val gameId: String, val home: Boolean, val from: String, val atMs: Long, val followedScorer: String?)

/** What the card shows now, and the last score change (a new object each time). */
internal class HomeSportsState(val game: SportsEvent?, val goal: HomeGoal?)

/** Basketball's score moves every few seconds: no goal show for it, the figure just rolls. */
internal fun isBigScore(ev: SportsEvent): Boolean = SportsCatalog.league(ev.leagueId)?.sport != Sport.BASKETBALL

/** Your teams' games for Home's top card, kept up to date while Home is on screen. Only while Sports is on. */
@Composable
internal fun rememberHomeSportsState(): HomeSportsState {
    val context = LocalContext.current
    val repo = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, SportsEntryPoint::class.java).sportsRepository()
    }
    val gamesFlow = remember(repo) {
        // Once a minute as well, for the day changing and a game drawing near with no new scores.
        val minutes = flow { while (true) { emit(System.currentTimeMillis()); delay(60_000) } }
        combine(repo.events, repo.follows, repo.settings, ShontiHomeCard.dismissed(context), minutes) { events, follows, settings, dismissed, _ ->
            pickHomeGames(events, follows, dismissed, settings.hideScores, System.currentTimeMillis())
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }
    val games by gamesFlow.collectAsStateWithLifecycle(emptyList())

    // Several live games take turns.
    var index by remember { mutableIntStateOf(0) }
    LaunchedEffect(games.map { it.id }) {
        index = 0
        while (games.size > 1) {
            delay(ROTATE_MS)
            index = (index + 1) % games.size
        }
    }

    var goal by remember { mutableStateOf<HomeGoal?>(null) }
    val lastScores = remember { HashMap<String, Pair<String?, String?>>() }
    LaunchedEffect(games) {
        games.forEachIndexed { i, g ->
            if (g.state != GameState.LIVE) return@forEachIndexed
            val now = g.home?.score to g.away?.score
            val before = lastScores.put(g.id, now)
            if (before == null || before == now) return@forEachIndexed
            val home = before.first != now.first
            val from = (if (home) before.first else before.second).orEmpty()
            val to = (if (home) now.first else now.second).orEmpty()
            // A goal taken back (VAR) only changes the figure.
            if ((to.toIntOrNull() ?: 0) <= (from.toIntOrNull() ?: 0)) return@forEachIndexed
            if (isBigScore(g)) index = i
            val scorer = (if (home) g.home else g.away)?.team
            val followed = scorer?.takeIf { repo.follows.value.followsTeam(g.leagueId, it.id) }?.name
            goal = HomeGoal(g.id, home, from, System.currentTimeMillis(), followed)
        }
    }

    // Fresher scores while a live game is on the card and Home is on screen, and no second alert for it.
    val live = games.filter { it.state == GameState.LIVE }.mapTo(LinkedHashSet()) { it.id }
    if (live.isNotEmpty()) {
        LifecycleStartEffect(repo) {
            repo.setGlancing(true)
            onStopOrDispose { repo.setGlancing(false) }
        }
        LifecycleStartEffect(live) {
            SportsLive.onHomeCard.value = live
            onStopOrDispose { SportsLive.onHomeCard.value = emptySet() }
        }
    }
    return HomeSportsState(games.getOrNull(index.coerceIn(0, (games.size - 1).coerceAtLeast(0))), goal)
}
