package com.nuvio.tv.core.diagnostics

import io.sentry.Breadcrumb
import io.sentry.SentryEvent
import io.sentry.protocol.Message
import io.sentry.protocol.SentryException
import io.sentry.protocol.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SentryPrivacyTest {

    private val key = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567ABCDEFGHIJKLMNOPQRST"

    @Test
    fun `links keep only the scheme and host`() {
        assertEquals("https://torrentio.example", SentryPrivacy.scrub("https://torrentio.example/realdebrid=$key/manifest.json"))
        assertEquals("http://nas.example:8080", SentryPrivacy.scrub("http://user:pass@nas.example:8080/a?b=c#d"))
        assertEquals("https://a.example", SentryPrivacy.scrub("https://a.example?token=short"))
        assertEquals("stremio://a.example", SentryPrivacy.scrub("stremio://a.example/x/manifest.json"))
    }

    @Test
    fun `text around a link is kept`() {
        assertEquals(
            "Unable to parse https://a.example while loading",
            SentryPrivacy.scrub("Unable to parse https://a.example/$key/stream/movie/tt1.json while loading")
        )
    }

    @Test
    fun `keys outside a link are removed`() {
        listOf(
            "/realdebrid=$key/stream", "torbox=short1", "Authorization: Bearer abc.def", "access_token\":\"abc\"",
            "apikey=xyz1", "bad key 123e4567-e89b-12d3-a456-426614174000"
        ).forEach { text ->
            val scrubbed = SentryPrivacy.scrub(text)
            listOf(key, "short1", "abc", "xyz1", "426614174000").forEach { assertFalse(scrubbed, it in scrubbed) }
        }
    }

    @Test
    fun `ordinary crash messages stay readable`() {
        listOf(
            "Attempt to invoke virtual method 'int java.lang.String.length()' on a null object reference",
            "com.nuvio.tv.ui.screens.player.PlayerRuntimeControllerInitializationKt",
            "Index 5 out of bounds for length 3",
            "Unable to resolve host \"api.example.com\": No address associated with hostname"
        ).forEach { assertEquals(it, SentryPrivacy.scrub(it)) }
    }

    @Test
    fun `an event loses its user, request and every link path`() {
        val event = SentryEvent().apply {
            user = User().apply { id = "1" }
            message = Message().apply { message = "m https://a.example/$key"; formatted = "f https://a.example/$key" }
            exceptions = listOf(SentryException().apply { type = "IOException"; value = "GET https://a.example/$key failed" })
        }
        SentryPrivacy.scrub(event)
        assertNull(event.user)
        assertEquals("m https://a.example", event.message?.message)
        assertEquals("f https://a.example", event.message?.formatted)
        assertEquals("GET https://a.example failed", event.exceptions?.single()?.value)
        assertEquals("IOException", event.exceptions?.single()?.type)
    }

    @Test
    fun `a breadcrumb is scrubbed in its message and data`() {
        val breadcrumb = Breadcrumb().apply {
            message = "open https://a.example/$key"
            setData("url", "https://a.example/$key")
            setData("status_code", 200)
        }
        SentryPrivacy.scrub(breadcrumb)
        assertEquals("open https://a.example", breadcrumb.message)
        assertEquals("https://a.example", breadcrumb.getData("url"))
        assertEquals(200, breadcrumb.getData("status_code"))
    }
}
