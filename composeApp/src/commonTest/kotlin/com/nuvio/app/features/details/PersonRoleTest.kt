package com.nuvio.app.features.details

import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals

class PersonRoleTest {
    private fun credits(role: PersonRole) =
        PersonRoleCredits(role, listOf(MetaPreview(id = "tmdb:1", type = "movie", name = "x")), emptyList())

    @Test
    fun jobsGoToTheirRole() {
        assertEquals(PersonRole.DIRECTING, PersonRole.ofCrewJob("Director"))
        assertEquals(PersonRole.CREW, PersonRole.ofCrewJob("Assistant Director"))
        assertEquals(PersonRole.WRITING, PersonRole.ofCrewJob("Screenplay"))
        assertEquals(PersonRole.PRODUCING, PersonRole.ofCrewJob("Executive Producer"))
        assertEquals(PersonRole.CREW, PersonRole.ofCrewJob(null))
    }

    @Test
    fun opensOnTheRoleThePersonWasPickedFor() {
        val both = listOf(credits(PersonRole.ACTING), credits(PersonRole.DIRECTING))
        assertEquals(PersonRole.DIRECTING, initialPersonRole(both, preferCrew = true))
        assertEquals(PersonRole.ACTING, initialPersonRole(both, preferCrew = false))
        assertEquals(PersonRole.DIRECTING, initialPersonRole(both.drop(1), preferCrew = false))
        assertEquals(null, initialPersonRole(emptyList(), preferCrew = true))
    }
}
