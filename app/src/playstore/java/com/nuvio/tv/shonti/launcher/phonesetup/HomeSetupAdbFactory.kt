package com.nuvio.tv.shonti.launcher.phonesetup

import android.content.Context

internal object HomeSetupAdbFactory {
    /** The Play Store flavor does not talk to the TV's debugging. */
    fun create(@Suppress("UNUSED_PARAMETER") context: Context): HomeSetupAdb? = null
}
