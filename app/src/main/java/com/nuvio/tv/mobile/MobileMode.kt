package com.nuvio.tv.mobile

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

/**
 * ShontiNuvio Sports port: NuvioTVLauncher also runs on phones, and the ported Sports pages ask these helpers
 * whether the phone layout is on screen. ShontiNuvio is a TV app, so the TV layout is always used.
 */
object MobileMode {
    /** True while a phone layout is on screen: never in ShontiNuvio. */
    const val scaffoldShown: Boolean = false
}

/** [tv] on a TV (the only layout here). */
@Suppress("UNUSED_PARAMETER")
@Composable
fun mobileDp(tv: Dp, mobile: Dp): Dp = tv

/** The phone's tap-to-go-back target; nothing on a TV. */
@Suppress("UNUSED_PARAMETER")
@Composable
fun Modifier.mobileTapBack(onBack: () -> Unit): Modifier = this
