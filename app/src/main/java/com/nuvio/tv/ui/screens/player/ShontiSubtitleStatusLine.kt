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
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun ShontiSubtitleStatusLine(modifier: Modifier = Modifier) {
    val line by ShontiEmbeddedSubs.statusLine.collectAsState()
    val last = remember { arrayOf("") }
    line?.let { last[0] = it }
    AnimatedVisibility(visible = line != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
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
