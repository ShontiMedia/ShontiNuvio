package com.nuvio.tv.ui.screens.home

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.nuvio.tv.ui.reshaped.pillnav.PillNavMetrics
import com.nuvio.tv.ui.reshaped.pillnav.PillNavTokens
import kotlinx.coroutines.delay
import java.util.Date

/**
 * ShontiNuvio: the time in the top corner of Home (idea from Nuvio Cha1m, 2026-12-08). On by default, switch on the
 * Shonti settings page. Follows the device's 12/24-hour setting and wakes once a minute only.
 */
internal object ShontiHomeClock {
    private const val PREFS = "shonti_home"
    private const val KEY_CLOCK = "clock"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CLOCK, true)

    fun setEnabled(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_CLOCK, on).apply()
    }
}

/**
 * With the top pill menu the time sits in the menu row, in the corner beside the pill. The pill gets wider with more
 * tabs, so when the gap left beside it is too narrow the time moves inside the top picture, clear of its corner.
 */
@Composable
internal fun ShontiHomeClockOverlay(pillNavOn: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    if (!remember { ShontiHomeClock.isEnabled(context) }) return
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    val text = remember(now) { DateFormat.getTimeFormat(context).format(now) }
    val style = LocalTextStyle.current.merge(
        TextStyle(color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    )
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val textWidthPx = remember(text, style, measurer) { measurer.measure(text, style, maxLines = 1).size.width }
        val fitsBesidePill = with(LocalDensity.current) {
            val gapPx = (constraints.maxWidth - PillNavMetrics.barWidthPx) / 2f
            textWidthPx + (ROW_SIDE_MARGIN + MIN_PILL_GAP).toPx() <= gapPx
        }
        if (pillNavOn && fitsBesidePill) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = PillNavTokens.barTopGap, end = ROW_SIDE_MARGIN)
                    .height(PillNavTokens.barHeight),
                contentAlignment = Alignment.Center,
            ) {
                Text(text, style = style, maxLines = 1)
            }
        } else {
            val top = if (pillNavOn) PICTURE_TOP + PICTURE_INSET else 20.dp
            val end = if (pillNavOn) PICTURE_SIDE + PICTURE_INSET else ROW_SIDE_MARGIN
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = top, end = end)
                    .background(Color(0x66000000), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(text, style = style, maxLines = 1)
            }
        }
    }
}

private val ROW_SIDE_MARGIN = 32.dp
private val MIN_PILL_GAP = 12.dp

// Where the Home top picture starts under the pill menu.
private val PICTURE_TOP = 70.dp
private val PICTURE_SIDE = 48.dp
private val PICTURE_INSET = 14.dp
