package com.nuvio.tv.core.network

import okhttp3.Interceptor
import java.io.IOException
import java.net.Proxy

/**
 * Request tag for a link that someone else wrote and the user has not approved yet. Such a request may not reach
 * the home network: [interceptor] stops every hop that is connected to a local address, before anything is sent.
 */
object PublicOnlyRequest {

    class LocalAddressException(host: String) : IOException("Local network address needs the user's approval: $host")

    /** Network interceptor: it sees redirects too, and the address a public name really led to. */
    val interceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        if (request.tag(PublicOnlyRequest::class.java) != null) {
            val route = chain.connection()?.route()
            // Behind a proxy the address is the proxy's own, which may well be local.
            val address = route?.takeIf { it.proxy.type() == Proxy.Type.DIRECT }?.socketAddress?.address
            if (LocalNetworkHosts.isLocal(request.url.host) || (address != null && PublicOnlyNetwork.isLocalAddress(address))) {
                throw LocalAddressException(request.url.host)
            }
        }
        chain.proceed(request)
    }
}
