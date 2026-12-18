package com.nuvio.tv.shonti.launcher.phonesetup

import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/** What the phone page needs to know about this TV's debugging switches, read without adb. */
internal object TvDebugging {
    const val NETWORK_PORT = 5555

    /** Pairing with a code exists from Android 11; the Shield and Fire TV only have network debugging. */
    val pairsWithCode: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            !Build.MANUFACTURER.equals("NVIDIA", ignoreCase = true) &&
            !Build.MANUFACTURER.equals("Amazon", ignoreCase = true)

    fun developerOptionsOn(context: Context): Boolean = global(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)

    /** Some Android versions hide this from apps; then the network announcement tells ([TvAdbWatcher]). */
    fun wirelessOn(context: Context): Boolean = global(context, "adb_wifi_enabled")

    /** Network debugging answers on this TV. Blocking. */
    fun networkOpen(): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", NETWORK_PORT), 300) }
        true
    }.getOrDefault(false)

    /** Opens the TV screen the person needs next: the developer options, or "About" to switch them on. */
    fun openTvSettings(context: Context) {
        val actions = if (developerOptionsOn(context)) {
            listOf(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_SETTINGS)
        } else {
            listOf(Settings.ACTION_DEVICE_INFO_SETTINGS, Settings.ACTION_SETTINGS)
        }
        actions.any { action ->
            runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }

    private fun global(context: Context, key: String): Boolean =
        runCatching { Settings.Global.getInt(context.contentResolver, key, 0) == 1 }.getOrDefault(false)
}

/**
 * Listens for this TV's own wireless debugging on the home network, so the person types only the six digits and
 * never a port. Other TVs announce the same services: only this TV's own addresses count.
 */
internal class TvAdbWatcher(context: Context) {
    private val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    private val ownAddresses = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .mapNotNull { it.hostAddress?.substringBefore('%') }.toSet()
    }.getOrDefault(emptySet())

    @Volatile var wirelessSeen = false
        private set
    @Volatile var pairingPort: Int? = null
        private set
    private var pairingName: String? = null
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()

    fun start() {
        if (nsd == null || listeners.isNotEmpty()) return
        listen("_adb-tls-connect._tcp", onFound = { _, _ -> wirelessSeen = true }, onLost = {})
        listen(
            "_adb-tls-pairing._tcp",
            onFound = { name, port -> pairingName = name; pairingPort = port },
            onLost = { name -> if (name == pairingName) pairingPort = null },
        )
    }

    fun stop() {
        listeners.forEach { runCatching { nsd?.stopServiceDiscovery(it) } }
        listeners.clear()
    }

    private fun listen(type: String, onFound: (String, Int) -> Unit, onLost: (String) -> Unit) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(service: NsdServiceInfo) = onLost(service.serviceName.orEmpty())
            override fun onServiceFound(service: NsdServiceInfo) = resolve(service, RESOLVE_TRIES, onFound)
        }
        if (runCatching { nsd?.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess) listeners += listener
    }

    /** Older Android resolves one service at a time and answers "already active" to the next: try again shortly. */
    private fun resolve(service: NsdServiceInfo, triesLeft: Int, onFound: (String, Int) -> Unit) {
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && triesLeft > 0) {
                    main.postDelayed({ resolve(service, triesLeft - 1, onFound) }, 400L)
                }
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                val host = info.host?.hostAddress?.substringBefore('%')
                if (host != null && host in ownAddresses) onFound(info.serviceName.orEmpty(), info.port)
            }
        }
        @Suppress("DEPRECATION")
        runCatching { nsd?.resolveService(service, listener) }
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private companion object {
        const val RESOLVE_TRIES = 10
    }
}
