package com.nuvio.tv.shonti.launcher.phonesetup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.nuvio.tv.R

/**
 * Keeps ShontiNuvio answering the phone while the TV's own settings are in front (newer Android freezes apps in the
 * background). Runs only during the phone setup of the Home button, see [HomePhoneSetup].
 */
class HomePhoneSetupService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(CHANNEL, getString(R.string.shonti_phone_setup_title), NotificationManager.IMPORTANCE_LOW)
                )
            }
            startForeground(
                NOTIFICATION_ID,
                NotificationCompat.Builder(this, CHANNEL)
                    .setContentTitle(getString(R.string.shonti_phone_setup_title))
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setOngoing(true)
                    .setSilent(true)
                    .build()
            )
        } catch (e: Exception) {
            Log.w("HomePhoneSetup", "Not allowed to run in front", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "shonti_phone_setup"
        private const val NOTIFICATION_ID = 9541

        internal fun start(context: Context) {
            runCatching {
                val intent = Intent(context, HomePhoneSetupService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
            }.onFailure { Log.w("HomePhoneSetup", "Could not start the service", it) }
        }

        internal fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, HomePhoneSetupService::class.java)) }
        }
    }
}
