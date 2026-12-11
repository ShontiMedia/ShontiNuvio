package com.nuvio.tv.core.sync.androidtv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.tvprovider.media.tv.TvContractCompat

class TvChannelBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            TvContractCompat.ACTION_INITIALIZE_PROGRAMS -> {
                // ShontiNuvio launcher mode: the Home button service may have been switched off since.
                if (intent.action == Intent.ACTION_BOOT_COMPLETED) com.nuvio.tv.shonti.launcher.ShontiLauncher.repairService(context)
                TvChannelRefreshJobService.scheduleImmediate(context)
            }
        }
    }
}
