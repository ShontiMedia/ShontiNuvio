package com.nuvio.app.core.network

import java.util.Locale

/**
 * Hosts that live on the user's own network (loopback, private IPv4/IPv6 ranges, mDNS / home suffixes).
 *
 * Only these may ever be reached without certificate checks: a self-signed Plex/Jellyfin/WebDAV box at
 * home is expected, a broken certificate on a public host is not (that is what an interceptor looks like).
 * The check is on the name/literal only, no DNS lookup, so a public name never passes.
 */
internal object LocalNetworkHosts {

    private val localSuffixes = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain")

    fun isLocal(host: String?): Boolean {
        val h = host?.trim()?.trim('[', ']')?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        if (h.isEmpty()) return false
        if (h == "localhost" || localSuffixes.any { h.endsWith(it) }) return true
        if (':' in h) return isLocalIpv6(h)
        return isLocalIpv4(h)
    }

    private fun isLocalIpv4(h: String): Boolean {
        val parts = h.split('.')
        if (parts.size != 4) return false
        val n = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return false
            part.toInt().also { if (it > 255) return false }
        }
        return n[0] == 10 ||
            n[0] == 127 ||
            (n[0] == 192 && n[1] == 168) ||
            (n[0] == 172 && n[1] in 16..31) ||
            (n[0] == 169 && n[1] == 254) ||
            (n[0] == 100 && n[1] in 64..127)
    }

    private fun isLocalIpv6(h: String): Boolean {
        val addr = h.substringBefore('%')
        if (addr == "::1") return true
        if (addr.startsWith("::ffff:")) return isLocalIpv4(addr.removePrefix("::ffff:"))
        val first = addr.substringBefore(':')
        if (first.isEmpty() || first.length > 4) return false
        val group = first.toIntOrNull(16) ?: return false
        // fc00::/7 unique local, fe80::/10 link local
        return (group and 0xFE00) == 0xFC00 || (group and 0xFFC0) == 0xFE80
    }
}
