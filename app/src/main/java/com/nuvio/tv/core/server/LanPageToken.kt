package com.nuvio.tv.core.server

import fi.iki.elonen.NanoHTTPD
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Access token for the phone-setup pages that the TV serves on the local network while a QR screen is open.
 *
 * Without it, anyone on the same Wi-Fi (or a web page open on any phone there) could read addon URLs, which
 * often hold a debrid key, or change settings. The token travels in the QR link (`/?t=...`); the page answer
 * sets it as a same-site cookie, so the page's own requests carry it without any change to the page.
 */
class LanPageToken(name: String) {

    private val cookieName = "nuvio_$name"

    val value: String = buildString {
        val random = SecureRandom()
        repeat(TOKEN_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
    }

    /** The link for the QR code: [base] is `http://ip:port`. */
    fun url(base: String): String = "${base.trimEnd('/')}/?t=$value"

    fun isAuthorized(session: NanoHTTPD.IHTTPSession): Boolean {
        val given = session.parameters["t"]?.firstOrNull()
            ?: session.headers[HEADER]
            ?: cookie(session.headers["cookie"])
            ?: return false
        return MessageDigest.isEqual(given.toByteArray(), value.toByteArray())
    }

    private fun cookie(header: String?): String? = header
        ?.split(';')
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("$cookieName=") }
        ?.substringAfter('=')

    /**
     * Wraps a server's own handler: requests without the token get 403 (the logo stays public, it holds no
     * data), and every answer renews the cookie.
     */
    fun guard(session: NanoHTTPD.IHTTPSession, handler: () -> NanoHTTPD.Response): NanoHTTPD.Response {
        if (session.method == NanoHTTPD.Method.GET && session.uri == "/logo.png") return handler()
        if (!isAuthorized(session)) {
            return NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.FORBIDDEN,
                "text/plain; charset=utf-8",
                "This link has expired. Scan the QR code on the TV again."
            ).apply { closeConnection(true) }
        }
        return handler().apply {
            addHeader("Set-Cookie", "$cookieName=$value; Path=/; SameSite=Strict; HttpOnly")
            addHeader("Cache-Control", "no-store")
        }
    }

    private companion object {
        const val HEADER = "x-nuvio-token"
        const val TOKEN_LENGTH = 16
        const val ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"
    }
}
