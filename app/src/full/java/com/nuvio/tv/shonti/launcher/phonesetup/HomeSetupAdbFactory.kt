package com.nuvio.tv.shonti.launcher.phonesetup

import android.content.Context

internal object HomeSetupAdbFactory {
    fun create(context: Context): HomeSetupAdb? = LoopbackHomeSetupAdb(context.applicationContext)
}
