package com.nuvio.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text

/** A title's place in a top 10 row, on a dark tab in the card's top start corner, or its bottom end one (after NuvioAlpha's corner format, GPL-3). */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TopTenBadge(place: Int, modifier: Modifier = Modifier, bottomEnd: Boolean = false) {
    Text(
        text = place.toString(),
        color = Color.White,
        fontSize = 22.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Black,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .background(Color(0xFF0D0E11), if (bottomEnd) RoundedCornerShape(topStart = 12.dp) else RoundedCornerShape(bottomEnd = 12.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}
