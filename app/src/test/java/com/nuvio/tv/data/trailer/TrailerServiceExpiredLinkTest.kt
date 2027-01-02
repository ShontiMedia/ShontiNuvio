package com.nuvio.tv.data.trailer

import android.util.Log
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbVideoResult
import com.nuvio.tv.data.remote.api.TmdbVideosResponse
import com.nuvio.tv.domain.model.TmdbSettings
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class TrailerServiceExpiredLinkTest {
    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0
    }

    @After
    fun tearDown() = unmockkStatic(Log::class)

    @Test
    fun `a remembered trailer is looked up again once its address expired`() = runTest {
        var nowSeconds = 1_800_000_000L
        val clock = object : Clock() {
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId?) = this
            override fun instant(): Instant = Instant.ofEpochSecond(nowSeconds)
        }
        fun link(at: Long) = "https://r1.googlevideo.com/videoplayback?expire=${at + 6 * 3600}"
        val extractor = mockk<InAppYouTubeExtractor> {
            every { isRateLimited() } returns false
            coEvery { extractPlaybackSource(any(), any()) } answers { TrailerPlaybackSource(videoUrl = link(nowSeconds)) }
        }
        val tmdbApi = mockk<TmdbApi> {
            coEvery { getMovieVideos(any(), any(), any()) } returns Response.success(
                TmdbVideosResponse(id = 1, results = listOf(TmdbVideoResult(site = "YouTube", key = "abcdefghijk", type = "Trailer")))
            )
        }
        val service = TrailerService(
            trailerApi = mockk(relaxed = true),
            tmdbApi = tmdbApi,
            inAppYouTubeExtractor = extractor,
            tmdbSettingsDataStore = mockk<TmdbSettingsDataStore> {
                every { settings } returns MutableStateFlow(TmdbSettings(language = "en", useTrailers = true))
            },
            tmdbService = mockk<TmdbService> { every { apiKey() } returns "tmdb-key" },
            clock = clock
        )
        suspend fun ask() = service.getTrailerPlaybackSource("Film", "2024", "1", "movie")?.videoUrl

        val first = link(nowSeconds)
        assertEquals(first, ask())
        nowSeconds += 3600
        assertEquals(first, ask())
        nowSeconds += 24 * 3600
        assertEquals(link(nowSeconds), ask())
        coVerify(exactly = 2) { extractor.extractPlaybackSource(any(), any()) }
    }
}
