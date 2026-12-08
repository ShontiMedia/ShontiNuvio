package com.nuvio.tv.core.network

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// ShontiNuvio: encrypted DNS (DNS over HTTPS, Cloudflare) on by default. Some Israeli home providers and routers
// (for example Bezeq's "cyber protection") block add-on, debrid and subtitle hosts at their DNS; an encrypted lookup
// goes around that. When Cloudflare cannot be reached every lookup falls back to the system DNS, and names only the
// home network knows (.local, .lan, IP addresses, single-word names) always use the system DNS.
// The caching/fallback resolver below is from NuvioTV Arc (ysosrs123) as used in AsafNuvio TV (GPL-3.0).

/** Names that only the home network knows, which a public DNS service cannot answer. */
fun isLocalName(hostname: String): Boolean {
    val host = hostname.trimEnd('.').lowercase()
    if (host.isEmpty() || '.' !in host || ':' in host) return true
    if (IPV4_LITERAL.matches(host)) return true
    return LOCAL_SUFFIXES.any { host.endsWith(it) }
}

private val IPV4_LITERAL = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
private val LOCAL_SUFFIXES = listOf(
    ".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".localhost", ".arpa", ".corp", ".intranet",
    ".box", ".ts.net"
)

/**
 * Looks names up with a DNS-over-HTTPS service, one request per name at a time, keeps answers for a short while and
 * refreshes them in the background. When the service cannot be reached every lookup goes to [system] and a background
 * lookup checks the service again after each step of [backoffMs]; a real "no such name" answer is not retried with
 * [system], since that would bring back the answer the user is avoiding.
 */
internal class CachingDohDns(
    private val doh: Dns,
    private val system: Dns,
    private val now: () -> Long,
    private val background: (Runnable) -> Unit,
    private val onReachable: (Boolean) -> Unit = {},
    private val freshMs: Long = FRESH_MS,
    private val staleMs: Long = STALE_MS,
    private val backoffMs: List<Long> = BACKOFF_MS
) : Dns {
    private class Entry(val addresses: List<InetAddress>, val at: Long)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val refreshing = ConcurrentHashMap.newKeySet<String>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val probing = AtomicBoolean(false)
    private val state = Any()

    @Volatile
    private var failedRounds = 0

    @Volatile
    private var probeAt = Long.MIN_VALUE

    private val unreachable: Boolean
        get() = failedRounds > 0

    override fun lookup(hostname: String): List<InetAddress> {
        if (isLocalName(hostname)) return system.lookup(hostname)
        val key = hostname.trimEnd('.').lowercase()
        cache[key]?.let { entry ->
            val age = now() - entry.at
            if (age < freshMs) return entry.addresses
            if (age < staleMs && !unreachable) {
                refreshLater(key)
                return entry.addresses
            }
        }
        if (unreachable) {
            probeLater(key)
            return system.lookup(hostname)
        }
        synchronized(locks.computeIfAbsent(key) { Any() }) {
            cache[key]?.takeIf { now() - it.at < freshMs }?.let { return it.addresses }
            if (unreachable) return system.lookup(hostname)
            return try {
                fetch(key)
            } catch (e: UnknownHostException) {
                if (!e.isUnreachable()) throw e
                wentUnreachable()
                system.lookup(hostname)
            }
        }
    }

    private fun fetch(key: String): List<InetAddress> {
        val addresses = try {
            doh.lookup(key)
        } catch (e: UnknownHostException) {
            cache.remove(key)
            throw e
        }
        cache[key] = Entry(addresses, now())
        return addresses
    }

    private fun refreshLater(key: String) {
        if (!refreshing.add(key)) return
        background(Runnable {
            try {
                synchronized(locks.computeIfAbsent(key) { Any() }) {
                    if (!unreachable) {
                        try {
                            fetch(key)
                        } catch (e: UnknownHostException) {
                            if (e.isUnreachable()) wentUnreachable()
                        }
                    }
                }
            } finally {
                refreshing.remove(key)
            }
        })
    }

    private fun probeLater(key: String) {
        if (now() < probeAt || !probing.compareAndSet(false, true)) return
        background(Runnable {
            try {
                fetch(key)
                backReachable()
            } catch (e: UnknownHostException) {
                if (e.isUnreachable()) probeFailed() else backReachable()
            } finally {
                probing.set(false)
            }
        })
    }

    private fun wentUnreachable() {
        synchronized(state) {
            if (failedRounds > 0) return
            failedRounds = 1
            probeAt = now() + backoffMs.first()
        }
        onReachable(false)
    }

    private fun probeFailed() = synchronized(state) {
        failedRounds++
        probeAt = now() + backoffMs[minOf(failedRounds, backoffMs.size) - 1]
    }

    private fun backReachable() {
        synchronized(state) {
            if (failedRounds == 0) return
            failedRounds = 0
        }
        onReachable(true)
    }

    companion object {
        const val FRESH_MS = 60_000L
        const val STALE_MS = 300_000L
        val BACKOFF_MS = listOf(60_000L, 120_000L, 300_000L, 900_000L)
    }
}

/** Asks for IPv4 addresses only, and for both kinds when a name has no IPv4 address. */
internal class Ipv4FirstDoh(private val ipv4: Dns, private val both: Dns) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = try {
            ipv4.lookup(hostname)
        } catch (e: UnknownHostException) {
            if (e.isUnreachable()) throw e
            emptyList()
        }
        return addresses.ifEmpty { both.lookup(hostname) }
    }
}

/** OkHttp's DoH reports a failed call as UnknownHostException with the I/O error as its cause. */
internal fun UnknownHostException.isUnreachable(): Boolean {
    val cause = cause ?: return false
    return cause !is UnknownHostException
}


object ShontiDns : Dns {
    private const val TAG = "ShontiDns"
    private const val PREFS = "shonti_network_dns"
    private const val KEY_ENCRYPTED = "encrypted"
    private val DOH_URL = "https://cloudflare-dns.com/dns-query".toHttpUrl()
    private val BOOTSTRAP = listOf("1.1.1.1", "1.0.0.1")
    private val WARM_HOSTS = listOf("shonti-nuvio.dev", "api.themoviedb.org", "image.tmdb.org", "v3-cinemeta.strem.io")

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var active: Lazy<Dns>? = null

    private val _encrypted = MutableStateFlow(false)
    val encrypted: StateFlow<Boolean> = _encrypted.asStateFlow()

    private val _reachable = MutableStateFlow(true)
    val reachable: StateFlow<Boolean> = _reachable.asStateFlow()

    private val refresher by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "shonti-dns-refresh").apply { isDaemon = true } }
    }

    private val dohClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 32 })
            .connectTimeout(1, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(2, TimeUnit.SECONDS)
            .build()
    }

    /** Call once at app start, before any network client is used. Unset = on. */
    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        apply(p.getBoolean(KEY_ENCRYPTED, true))
    }

    fun setEncrypted(on: Boolean) {
        prefs?.edit()?.putBoolean(KEY_ENCRYPTED, on)?.apply()
        apply(on)
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val dns = active?.value ?: return Dns.SYSTEM.lookup(hostname)
        return dns.lookup(hostname)
    }

    private fun apply(on: Boolean) {
        _encrypted.value = on
        _reachable.value = true
        active = if (!on) {
            null
        } else lazy {
            CachingDohDns(
                doh = buildDoh(),
                system = Dns.SYSTEM,
                now = SystemClock::elapsedRealtime,
                background = { refresher.execute(it) },
                onReachable = { ok ->
                    if (_reachable.value != ok) {
                        _reachable.value = ok
                        Log.w(TAG, if (ok) "encrypted DNS reachable again" else "encrypted DNS unreachable, using system DNS")
                    }
                },
            )
        }
        Log.i(TAG, "encrypted=$on")
        val warming = active ?: return
        refresher.execute { WARM_HOSTS.forEach { host -> runCatching { warming.value.lookup(host) } } }
    }

    private fun buildDoh(): Dns {
        fun doh(includeIPv6: Boolean) = DnsOverHttps.Builder()
            .client(dohClient)
            .url(DOH_URL)
            .includeIPv6(includeIPv6)
            .resolvePrivateAddresses(true)
            .bootstrapDnsHosts(BOOTSTRAP.map(InetAddress::getByName))
            .build()
        return Ipv4FirstDoh(doh(includeIPv6 = false), doh(includeIPv6 = true))
    }
}
