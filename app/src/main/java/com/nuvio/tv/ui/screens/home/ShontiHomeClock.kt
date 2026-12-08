package com.nuvio.tv.ui.screens.home

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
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

@Composable
internal fun ShontiHomeClockOverlay(modifier: Modifier = Modifier) {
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
    Box(
        modifier
            .background(Color(0x66000000), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(text, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
