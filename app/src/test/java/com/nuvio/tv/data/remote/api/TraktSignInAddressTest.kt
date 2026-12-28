package com.nuvio.tv.data.remote.api

import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.http.GET
import retrofit2.http.POST

/** Trakt drops the oauth routes of api.trakt.tv on 1 February 2027. */
class TraktSignInAddressTest {

    @Test
    fun `every sign-in call goes to the auth host`() {
        val paths = TraktApi::class.java.declaredMethods.flatMap { method ->
            listOfNotNull(
                method.getAnnotation(POST::class.java)?.value,
                method.getAnnotation(GET::class.java)?.value
            )
        }
        assertEquals(
            setOf("device/code", "device/token", "token", "revoke").map { "https://auth.trakt.tv/oauth/$it" }.toSet(),
            paths.filter { "oauth/" in it }.toSet()
        )
    }
}
