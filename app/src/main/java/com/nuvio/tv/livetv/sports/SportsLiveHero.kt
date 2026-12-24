package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * A live game, big: the card split on a slant into the two teams' colours, both logos large, the
 * score in the middle with the clock and the channel under it, and how far the game is along the
 * bottom. Flat colours and one path, like the other cards, so it stays light on slow boxes.
 * Events without two teams (a race, a fight card) keep the regular [GameCard].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LiveHeroCard(
    ev: SportsEvent,
    follows: SportsFollows,
    channel: String?,
    now: Long,
    use24h: Boolean,
    hideScores: Boolean,
    playing: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val league = SportsCatalog.league(ev.leagueId)
    val sport = league?.sport ?: Sport.OTHER
    val sides = ev.ordered(sport)
    if (sides.size != 2) {
        GameCard(ev, follows, now, use24h, hideScores, playing, modifier, onClick, onLongClick)
        return
    }
    var focused by remember { mutableStateOf(false) }
    val focusOwner = remember(ev.id) { Any() }
    DisposableEffect(focusOwner) { onDispose { GameFocus.changed(focusOwner, ev, false) } }
    val accent = NuvioTheme.colors.Secondary
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val first = bandColor(teamColor(sides[0].team))
    val second = bandColor(teamColor(sides[1].team))
    // The first team sits at the start of the row: on the left, or on the right in Hebrew.
    val leftColor = if (rtl) second else first
    val rightColor = if (rtl) first else second
    val showScore = ev.hasScore && !hideScores
    val lead = if (showScore) sides.maxByOrNull { it.score?.toDoubleOrNull() ?: 0.0 } else null
    val tied = showScore && sides[0].score == sides[1].score

    Box(
        modifier
            .fillMaxWidth()
            .height(124.dp)
            .sportsFrame(focused, playing, accent, radius = 16.dp)
            .drawBehind {
                val w = size.width
                val h = size.height
                val slant = w * 0.08f
                drawRect(leftColor)
                val right = Path().apply {
                    moveTo(w / 2 + slant, 0f); lineTo(w, 0f); lineTo(w, h); lineTo(w / 2 - slant, h); close()
                }
                drawPath(right, rightColor)
                // Darker at the bottom, so the clock and the channel read on any colour.
                drawRect(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.45f)))
            }
            .onFocusChanged { focused = it.isFocused; GameFocus.changed(focusOwner, ev, it.isFocused) }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            HeroTeam(sides[0], follows.followsTeam(ev.leagueId, sides[0].team.id), Modifier.weight(1f))
            Column(Modifier.widthIn(min = 120.dp).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                league?.let {
                    LiveText(
                        it.name,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 8.dp, vertical = 1.dp),
                        color = Color.White, size = 9.sp, weight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (showScore) Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreLabel(ev.id, sides[0].score.orEmpty(), !tied && sides[0] != lead, 30.sp, teamId = sides[0].team.id)
                    LiveText("-", color = Color.White.copy(alpha = 0.7f), size = 22.sp, weight = FontWeight.Black)
                    ScoreLabel(ev.id, sides[1].score.orEmpty(), !tied && sides[1] != lead, 30.sp, teamId = sides[1].team.id)
                } else LiveText("vs", color = Color.White.copy(alpha = 0.8f), size = 20.sp, weight = FontWeight.Black)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (playing) PlayingBadge() else {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(SportsLook.Live))
                        Spacer(Modifier.width(5.dp))
                        LiveText(com.nuvio.tv.livetv.ui.gameStatusText(ev, cornerStatus(ev, use24h, hideScores)).ifBlank { "LIVE" }, color = Color.White, size = 11.sp, weight = FontWeight.Black)
                    }
                }
                channel?.let {
                    Spacer(Modifier.height(4.dp))
                    LiveText(
                        it,
                        modifier = Modifier.widthIn(max = 130.dp).clip(RoundedCornerShape(7.dp)).background(Color.Black.copy(alpha = 0.4f)).padding(horizontal = 8.dp, vertical = 2.dp),
                        color = Color.White, size = 9.sp, weight = FontWeight.Black
                    )
                }
            }
            HeroTeam(sides[1], follows.followsTeam(ev.leagueId, sides[1].team.id), Modifier.weight(1f))
        }
        GameProgress(progressOf(ev, now), Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

@Composable
private fun HeroTeam(side: Side, followed: Boolean, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        TeamLogo(side.team, 50.dp)
        Spacer(Modifier.height(4.dp))
        LiveText(side.rankedName() + if (followed) " ★" else "", color = Color.White, size = 13.sp, weight = FontWeight.ExtraBold)
        side.record?.takeIf { it.isNotBlank() }?.let { LiveText(it, color = Color.White.copy(alpha = 0.65f), size = 9.sp, weight = FontWeight.SemiBold) }
    }
}

/** The heading over one league's games in the schedule: its logo and name, with the count. */
@Composable
internal fun LeagueHeader(league: League?, count: Int) {
    Row(Modifier.fillMaxWidth().padding(top = SportsSpace.SectionTop), verticalAlignment = Alignment.CenterVertically) {
        LeagueMark(league, 22.dp)
        Spacer(Modifier.width(8.dp))
        LiveText(league?.name ?: "Other", color = Color.White, size = 12.sp, weight = FontWeight.Black)
        Spacer(Modifier.weight(1f))
        LiveText(if (count == 1) "1 game" else "$count games", color = SportsLook.Dim, size = 11.sp, weight = FontWeight.Bold)
    }
}
