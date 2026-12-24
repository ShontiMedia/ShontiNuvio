package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.Video
import org.junit.Assert.assertEquals
import org.junit.Test

class SeasonWatchedFractionsTest {
    private fun video(season: Int?, episode: Int?) = Video(
        id = "$season:$episode", title = "", released = null, thumbnail = null,
        season = season, episode = episode, overview = null
    )

    @Test
    fun `each season shows the watched share of its episodes`() {
        val videos = listOf(video(1, 1), video(1, 2), video(2, 1), video(2, 2), video(2, 2), video(3, 1), video(null, null))
        val watched = setOf(1 to 1, 1 to 2, 2 to 1)
        assertEquals(mapOf(1 to 1f, 2 to 0.5f, 3 to 0f), seasonWatchedFractions(videos) { it in watched })
    }
}
