package com.nuvio.app.shonti

import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.isIos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random

/**
 * ShontiNuvio: anonymous unique-install count (owner request 2026-12-11, same as the TV app's ShontiInstallPing).
 * On its first start the app makes up a random id and keeps it in ShontiStorage; at most once a day it sends
 * { id, platform: "android" | "ios", version } to shonti-nuvio.dev/api/public/app/ping. No account, address or device
 * data; the server stores only a hash of the id. Best effort: a failed ping is retried on the next start.
 */
internal object ShontiInstallPing {
    private const val KEY_ID = "install_ping_id"
    private const val KEY_DAY = "install_ping_day"
    private const val PING_URL = "https://shonti-nuvio.dev/api/public/app/ping"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false

    fun onAppStart() {
        if (started) return
        started = true
        scope.launch { runCatching { pingIfDue() } }
    }

    private suspend fun pingIfDue() {
        // UTC day number
        val today = (kotlin.time.Clock.System.now().toEpochMilliseconds() / 86_400_000L).toString()
        if (ShontiStorage.getString(KEY_DAY) == today) return
        val id = ShontiStorage.getString(KEY_ID)?.takeIf { it.length >= 16 }
            ?: Random.nextBytes(16).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                .also { ShontiStorage.putString(KEY_ID, it) }
        val body = buildJsonObject {
            put("id", id)
            put("platform", if (isIos) "ios" else "android")
            put("version", AppVersionConfig.VERSION_NAME)
        }.toString()
        val r = httpRequestRaw(
            method = "POST",
            url = PING_URL,
            headers = mapOf("Content-Type" to "application/json"),
            body = body,
        )
        if (r.status == 200) ShontiStorage.putString(KEY_DAY, today)
    }
}
