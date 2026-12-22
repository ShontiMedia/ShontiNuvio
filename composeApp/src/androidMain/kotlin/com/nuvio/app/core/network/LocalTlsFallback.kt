package com.nuvio.app.core.network

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Certificate checks stay on for every host. Only when a TLS check fails on a host that is on the user's own
 * network ([LocalNetworkHosts]) is the request retried without checks, minus credential headers. A broken
 * certificate on a public host is what an interceptor looks like, so that error goes back to the caller.
 */
internal object LocalTlsFallback {

    val CREDENTIAL_HEADERS = setOf("Authorization", "Proxy-Authorization", "Cookie")

    private val trustAllManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    internal val uncheckedSslContext: SSLContext by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAllManager), SecureRandom()) }
    }

    fun Request.withoutCredentials(): Request =
        newBuilder().apply { CREDENTIAL_HEADERS.forEach { removeHeader(it) } }.build()

    /**
     * Builds a client from [base] that skips certificate checks, but refuses any hop (redirects included)
     * whose host is not on the local network.
     */
    fun localOnlyUncheckedClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder()
            .cache(null)
            .sslSocketFactory(uncheckedSslContext.socketFactory, trustAllManager)
            .hostnameVerifier { _, _ -> true }
            .addNetworkInterceptor { chain ->
                val host = chain.request().url.host
                if (!LocalNetworkHosts.isLocal(host)) {
                    throw SSLPeerUnverifiedException("Unverified TLS is only allowed on the local network: $host")
                }
                chain.proceed(chain.request())
            }
            .build()

    /** Application interceptor: on a TLS failure, retries local-network hosts through [unchecked]. */
    fun interceptor(unchecked: () -> OkHttpClient): Interceptor = Interceptor { chain ->
        val request = chain.request()
        try {
            chain.proceed(request)
        } catch (e: SSLException) {
            if (!LocalNetworkHosts.isLocal(request.url.host)) throw e
            unchecked().newCall(request.withoutCredentials()).execute()
        }
    }
}
