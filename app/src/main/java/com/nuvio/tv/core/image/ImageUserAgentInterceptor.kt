package com.nuvio.tv.core.image

import com.nuvio.tv.BuildConfig
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Image hosts such as Wikimedia (upload./thumb.wikimedia.org) answer 403 to OkHttp's
 * default "okhttp/x.y" User-Agent, so folder covers linked from there stayed blank.
 * Sends a named User-Agent on image requests that don't set one themselves.
 */
internal class ImageUserAgentInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header("User-Agent") != null) return chain.proceed(request)
        return chain.proceed(
            request.newBuilder().header("User-Agent", USER_AGENT).build()
        )
    }

    companion object {
        val USER_AGENT = "ShontiNuvio-TV/${BuildConfig.VERSION_NAME} (+https://shonti-nuvio.dev/app)"
    }
}
