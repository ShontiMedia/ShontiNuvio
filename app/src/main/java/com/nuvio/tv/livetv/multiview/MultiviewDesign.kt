package com.nuvio.tv.livetv.multiview

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.nuvio.tv.livetv.ui.glass
import com.nuvio.tv.livetv.ui.glassColor

// ShontiNuvio Sports port: the two Multiview looks the Sports game strip shares (from NuvioTVLauncher's
// MultiviewDesign.kt, GPL-3.0). Multiview itself is not part of ShontiNuvio.

internal val MultiviewPanelShape = RoundedCornerShape(22.dp)
internal val MultiviewNeutralTag = Color.White.copy(alpha = 0.14f)

/** The floating glass card the pickers sit in: as dark as the play bar. */
@Composable
internal fun Modifier.multiviewPanel(level: String, shape: Shape = MultiviewPanelShape): Modifier =
    glass(glassColor(level), shape)
