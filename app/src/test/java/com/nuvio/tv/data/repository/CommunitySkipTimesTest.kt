package com.nuvio.tv.data.repository

import com.nuvio.tv.data.remote.api.IntroHaterSegment
import com.nuvio.tv.data.remote.api.SkipDbSegment
import com.nuvio.tv.data.remote.api.SkipDbSegments
import com.nuvio.tv.ui.screens.player.withFallbackCredits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommunitySkipTimesTest {

    private val twoHoursMs = 7_200_000L

    @Test
    fun `usable IntroHater times are kept and mapped to our types`() {
        val result = introHaterIntervals(
            listOf(
                IntroHaterSegment(1_300.0, 1_340.0, "Credits", 0),
                IntroHaterSegment(60.0, 95.5, "Intro", 3),
                IntroHaterSegment(0.0, 40.0, "Recap", null)
            )
        )
        assertEquals(listOf("recap", "intro", "outro"), result.map { it.type })
        assertEquals(60.0, result[1].startTime, 0.0)
    }

    @Test
    fun `guessed, voted down and impossible IntroHater times are dropped`() {
        val result = introHaterIntervals(
            listOf(
                IntroHaterSegment(0.0, 90.0, "Intro", 0),
                IntroHaterSegment(10.0, 50.0, "Intro", -1),
                IntroHaterSegment(-5.0, 30.0, "Intro", 0),
                IntroHaterSegment(10.0, 400.0, "Intro", 0),
                IntroHaterSegment(50.0, 20.0, "Recap", 0),
                IntroHaterSegment(Double.NaN, 20.0, "Recap", 0),
                IntroHaterSegment(null, 20.0, "Outro", 0),
                IntroHaterSegment(10.0, 40.0, "Ad", 0)
            )
        )
        assertEquals(emptyList<SkipInterval>(), result)
    }

    @Test
    fun `SkipDB credits without an end run to the end of the movie`() {
        val credits = skipDbCredits(SkipDbSegments(outro = SkipDbSegment(6_900_000, null, "exact")), twoHoursMs)!!
        assertEquals("movie-credits", credits.type)
        assertEquals(6_900.0, credits.startTime, 0.0)
        assertEquals(7_200.0, credits.endTime, 0.0)
    }

    @Test
    fun `SkipDB credits stop at a scene inside them`() {
        val segments = SkipDbSegments(
            outro = SkipDbSegment(6_900_000, 7_190_000, "shifted"),
            preview = SkipDbSegment(7_000_000, 7_050_000, "shifted")
        )
        assertEquals(7_000.0, skipDbCredits(segments, twoHoursMs)!!.endTime, 0.0)
    }

    @Test
    fun `SkipDB credits of another cut or in the first half are dropped`() {
        assertNull(skipDbCredits(SkipDbSegments(outro = SkipDbSegment(6_900_000, null, "out-of-range")), twoHoursMs))
        assertNull(skipDbCredits(SkipDbSegments(outro = SkipDbSegment(3_000_000, 3_100_000, "exact")), twoHoursMs))
        assertNull(skipDbCredits(SkipDbSegments(outro = SkipDbSegment(6_000_000, null, "exact")), twoHoursMs))
        assertNull(skipDbCredits(null, twoHoursMs))
    }

    @Test
    fun `fallback credits only fill a gap and stop before a known scene`() {
        val credits = listOf(SkipInterval(6_900.0, 7_200.0, "movie-credits", "skipdb"))
        val scene = SkipInterval(7_100.0, 7_150.0, "post-credits", "introdb")
        val known = listOf(SkipInterval(6_800.0, 7_200.0, "movie-credits", "introdb"))
        val chapter = listOf(SkipInterval(6_800.0, 7_200.0, "outro", "chapter"))
        assertEquals(known, known.withFallbackCredits(credits))
        assertEquals(chapter, chapter.withFallbackCredits(credits))
        assertEquals(credits, emptyList<SkipInterval>().withFallbackCredits(credits))
        assertEquals(7_100.0, listOf(scene).withFallbackCredits(credits).last().endTime, 0.0)
    }
}
