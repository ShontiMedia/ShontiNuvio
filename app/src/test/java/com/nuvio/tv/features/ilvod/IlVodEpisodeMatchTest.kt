package com.nuvio.tv.features.ilvod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IlVodEpisodeMatchTest {
    // הכרישים on mako: season 4; on TMDB the same episodes are season 6
    private fun ep(s: Int, e: Int, d: String?) = IlVodEpisode(season = s, episode = e, title = "", released = d)
    private val mako = listOf(ep(4, 2, "2023-09-23"), ep(4, 3, "2023-09-25"), ep(4, 11, "2024-11-29"), ep(4, 13, "2024-12-13"))

    @Test
    fun findsTheEpisodeByTmdbAirDate() {
        assertEquals(mako[2], IlVodEpisodeMatch.pick(mako, 6, 11, "2024-11-29"))
        assertEquals(mako[3], IlVodEpisodeMatch.pick(mako, 6, 13, "2024-12-14"))
    }

    @Test
    fun neverPlaysASameNumberedEpisodeFromAnotherYear() {
        assertNull(IlVodEpisodeMatch.pick(mako, 4, 3, "2020-07-12"))
        assertNull(IlVodEpisodeMatch.pick(mako, 2, 17, "2007-11-01"))
    }

    @Test
    fun usesSeasonAndEpisodeWhenTmdbHasNoDate() {
        assertEquals(mako[1], IlVodEpisodeMatch.pick(mako, 4, 3, null))
        val undated = listOf(ep(1, 2, null))
        assertEquals(undated[0], IlVodEpisodeMatch.pick(undated, 1, 2, "2024-01-01"))
    }
}
