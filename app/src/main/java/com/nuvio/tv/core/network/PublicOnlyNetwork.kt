package com.nuvio.tv.core.network

import okhttp3.Dns
import okhttp3.Interceptor
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * For code we did not write (JS scrapers): requests may only reach the public internet. Without this, a
 * scraper could probe the user's router, NAS or the app's own local servers (Telegram proxy, setup pages).
 * Checked twice: on the host name/literal of every hop ([interceptor], redirects included) and on every
 * address a name resolves to ([dns], so a public name pointing at 192.168.x.x is refused too).
 */
object PublicOnlyNetwork {

    class BlockedAddressException(host: String) : IOException("Local network address blocked for plugins: $host")

    fun dns(delegate: Dns): Dns = Dns { hostname ->
        if (LocalNetworkHosts.isLocal(hostname)) throw UnknownHostException("Local network address blocked for plugins: $hostname")
        val addresses = delegate.lookup(hostname).filterNot(::isLocalAddress)
        if (addresses.isEmpty()) throw UnknownHostException("Local network address blocked for plugins: $hostname")
        addresses
    }

    val interceptor: Interceptor = Interceptor { chain ->
        val host = chain.request().url.host
        if (LocalNetworkHosts.isLocal(host)) throw BlockedAddressException(host)
        chain.proceed(chain.request())
    }

    fun isLocalAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return true
        val bytes = address.address
        return when (address) {
            is Inet4Address -> {
                val first = bytes[0].toInt() and 0xFF
                val second = bytes[1].toInt() and 0xFF
                first == 0 || (first == 100 && second in 64..127) || (first == 198 && second in 18..19)
            }
            is Inet6Address -> (bytes[0].toInt() and 0xFE) == 0xFC // fc00::/7 unique local
            else -> false
        }
    }
}
