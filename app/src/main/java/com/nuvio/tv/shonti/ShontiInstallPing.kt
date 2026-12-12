package com.nuvio.tv.shonti

import android.content.Context
import android.os.Build
import com.nuvio.tv.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * ShontiNuvio: anonymous unique-install count (owner request 2026-12-11). On its first start the app makes up a random
 * id and keeps it in its own storage; at most once a day it sends { id, platform: "tv", version } to
 * shonti-nuvio.dev/api/public/app/ping. No account, address or device data; the server stores only a hash of the id.
 * Best effort: a failed ping is simply retried on the next start.
 */
object ShontiInstallPing {
    private const val PREFS = "shonti_install"
    private const val KEY_ID = "id"
    private const val KEY_DAY = "last_ping_day"
    private const val PING_URL = "https://shonti-nuvio.dev/api/public/app/ping"

    fun onAppStart(context: Context) {
        if (isEmulator()) return // the CI start-up smoke test opens every build on a fresh emulator: not a viewer
        val app = context.applicationContext
        Thread({ runCatching { pingIfDue(app) } }, "shonti-install-ping").apply { isDaemon = true }.start()
    }

    private fun isEmulator(): Boolean =
        Build.HARDWARE in setOf("goldfish", "ranchu") ||
            Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.contains("emulator") ||
            Build.PRODUCT.startsWith("sdk_") ||
            Build.PRODUCT.contains("emulator")

    private fun pingIfDue(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = (System.currentTimeMillis() / 86_400_000L).toString() // UTC day number (minSdk 24: no java.time)
        if (prefs.getString(KEY_DAY, null) == today) return
        val id = prefs.getString(KEY_ID, null) ?: UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString(KEY_ID, it).apply()
        }
        val conn = (URL(PING_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            val body = JSONObject().put("id", id).put("platform", "tv").put("version", BuildConfig.VERSION_NAME).toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode == 200) prefs.edit().putString(KEY_DAY, today).apply()
        } finally {
            conn.disconnect()
        }
    }
}
