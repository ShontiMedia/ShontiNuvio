package com.nuvio.app.features.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Tells when the phone got a network again, or moved to another one (Wi-Fi to mobile data). Connections opened
 * before that are usually dead, but nobody says so: a read on one of them waits until its own timeout.
 */
internal object NetworkReturn {
    private const val SETTLE_MS = 500L
    private val _count = MutableStateFlow(0)

    /** Goes up by one on every return or change. */
    val count: StateFlow<Int> = _count.asStateFlow()
    private var started = false

    @Synchronized
    fun start(context: Context) {
        if (started) return
        val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        started = runCatching {
            // The network there is now is reported first; that one is not a return.
            var isFirst = connectivity.activeNetwork != null
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (isFirst) isFirst = false else _count.value += 1
                }
            })
        }.isSuccess
    }

    /** Waits [delayMs], or, when the phone is offline, until a network is back (at most [offlineMs]). */
    suspend fun awaitRetry(context: Context, delayMs: Long, offlineMs: Long) {
        val seen = _count.value
        if (!started || !context.isDeviceOffline()) return delay(delayMs)
        if (withTimeoutOrNull(offlineMs) { _count.first { it != seen } } != null) delay(SETTLE_MS)
    }

    fun isUnmetered(context: Context): Boolean = runCatching {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }.getOrDefault(false)
}
