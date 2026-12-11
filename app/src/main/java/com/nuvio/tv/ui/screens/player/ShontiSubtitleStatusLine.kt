package com.nuvio.tv.ui.screens.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text

/**
 * ShontiNuvio: the live line while our Hebrew subtitle is being prepared ("הכתוביות בעברית בתרגום: 62%"), fed by the
 * status watcher in ShontiEmbeddedSubsTranslation.kt. Hidden when there is nothing to wait for.
 */
/** How long a subtitle status message stays on screen. */
private const val STATUS_LINE_VISIBLE_MS = 4_000L

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ShontiSubtitleStatusLine(modifier: Modifier = Modifier) {
    val status by ShontiEmbeddedSubs.statusLine.collectAsState()
    val preparing by ShontiEmbeddedSubs.preparingLine.collectAsState()
    val line = preparing ?: status
    val last = remember { arrayOf("") }
    line?.let { last[0] = it }
    // Shown for a few seconds only, when the message itself changes ("בתור" to "בתרגום", a rating thank-you...):
    // a new percentage alone does not bring it back, so it does not sit over the picture for the whole translation.
    val kind = line?.replace(Regex("[0-9]+"), "#")
    var shownKind by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var visible by remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(kind) {
        if (kind == null) {
            visible = false
            shownKind = null
        } else if (kind != shownKind) {
            shownKind = kind
            visible = true
            kotlinx.coroutines.delay(STATUS_LINE_VISIBLE_MS)
            visible = false
        }
    }
    AnimatedVisibility(visible = visible && line != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Text(
            text = "💬 " + last[0],
            color = Color.White,
            fontSize = 15.sp,
            style = androidx.tv.material3.LocalTextStyle.current.copy(textDirection = TextDirection.Rtl),
            modifier = Modifier
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 7.dp),
        )
    }
}

/**
 * ShontiNuvio instant mode: draws the Hebrew line of the moment from ShontiEmbeddedSubs.quickCues (translated a few
 * seconds earlier, see runQuickMode) while the full translation is still being made. [visible] is true while our
 * Hebrew track is the chosen one.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ShontiQuickSubtitleOverlay(visible: Boolean, modifier: Modifier = Modifier) {
    val cues by ShontiEmbeddedSubs.quickCues.collectAsState()
    if (!visible || cues.isEmpty()) return
    var text by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(cues) {
        while (true) {
            val pos = ShontiEmbeddedSubs.positionMs?.invoke()
            text = if (pos == null) null else cueAt(cues, pos)?.text
            kotlinx.coroutines.delay(120)
        }
    }
    val line = text ?: return
    Text(
        text = line,
        color = Color.White,
        fontSize = 26.sp,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        style = androidx.tv.material3.LocalTextStyle.current.copy(
            textDirection = TextDirection.Rtl,
            shadow = androidx.compose.ui.graphics.Shadow(
                color = Color.Black,
                offset = androidx.compose.ui.geometry.Offset(2f, 2f),
                blurRadius = 6f,
            ),
        ),
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** The cue showing at [pos] (cues sorted by start), or null between lines. */
internal fun cueAt(cues: List<ShontiEmbeddedSubs.QuickCue>, pos: Long): ShontiEmbeddedSubs.QuickCue? {
    var lo = 0
    var hi = cues.size - 1
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (cues[mid].startMs <= pos) {
            found = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    if (found < 0) return null
    // Overlapping lines: the latest one that started and has not ended.
    for (i in found downTo maxOf(0, found - 3)) if (cues[i].endMs >= pos) return cues[i]
    return null
}
