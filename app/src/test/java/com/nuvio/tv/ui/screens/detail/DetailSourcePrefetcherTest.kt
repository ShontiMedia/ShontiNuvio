package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.streams.PlaybackAvailability
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.ScraperInfo
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.StreamRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class DetailSourcePrefetcherTest {
    private var now = 0L
    private var lowRam = false
    private val repository = mockk<StreamRepository>()
    private val prefetcher = DetailSourcePrefetcher(repository, { now }, { lowRam })
    private val ready = PlaybackAvailability(isLoaded = true, serverStreams = { _, _ -> true })

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.i(any(), any()) } returns 0
        coEvery { repository.getCachedStreamsFromAllAddons(any(), any(), any(), any()) } returns null
        every { repository.getStreamsFromAllAddons(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            flowOf(NetworkResult.Loading)
    }

    @After
    fun tearDown() = unmockkStatic(android.util.Log::class)

    private fun movie(id: String) = DetailPrefetchTarget("movie", id, id, null, null)

    private fun verifySearches(count: Int) = verify(exactly = count) {
        repository.getStreamsFromAllAddons(any(), any(), any(), any(), any(), any(), any(), any(), any())
    }

    @Test
    fun `starts the same search Play would start`() = runTest {
        prefetcher.prefetch(DetailPrefetchTarget("series", "tt1:2:3", "tt1", 2, 3))
        verify(exactly = 1) {
            repository.getStreamsFromAllAddons("series", "tt1:2:3", 2, 3, false, null, false, false, "tt1")
        }
    }

    @Test
    fun `held results and weak devices start nothing`() = runTest {
        coEvery { repository.getCachedStreamsFromAllAddons("movie", "tt1", null, null) } returns emptyList<AddonStreams>()
        prefetcher.prefetch(movie("tt1"))
        lowRam = true
        prefetcher.prefetch(movie("tt2"))
        verifySearches(0)
    }

    @Test
    fun `browsing many pages stops at the limit until the window passes`() = runTest {
        repeat(8) { prefetcher.prefetch(movie("tt$it")) }
        verifySearches(DetailSourcePrefetcher.MAX_PER_WINDOW)
        now += DetailSourcePrefetcher.WINDOW_MS
        prefetcher.prefetch(movie("tt9"))
        verifySearches(DetailSourcePrefetcher.MAX_PER_WINDOW + 1)
    }

    @Test
    fun `targets the movie or the episode Play would open`() {
        assertEquals(movie("tt1"), detailPrefetchTarget("movie", "tt1", false, false, null, ready))
        assertEquals(
            DetailPrefetchTarget("series", "tt1:2:3", "tt1", 2, 3),
            detailPrefetchTarget("series", "tt1", true, true, episode, ready)
        )
    }

    @Test
    fun `waits for the next episode and leaves live, Usenet and unloaded sources alone`() {
        assertNull(detailPrefetchTarget("series", "tt1", true, false, episode, ready))
        assertNull(detailPrefetchTarget("tv", "ch1", false, false, null, ready))
        assertNull(detailPrefetchTarget("movie", "tt1", false, false, null, ready.copy(usenetReady = true)))
        assertNull(detailPrefetchTarget("movie", "tt1", false, false, null, PlaybackAvailability()))
    }

    @Test
    fun `weak boxes search ahead with two plugins, stronger ones with the whole repository`() {
        val plugin = mockk<ScraperInfo> {
            every { enabled } returns true
            every { supportsType("movie") } returns true
        }
        fun target(plugins: Int, constrained: Boolean) = detailPrefetchTarget(
            "movie", "tt1", false, false, null, ready.copy(scrapers = List(plugins) { plugin }), maxPrefetchPlugins(constrained)
        )
        assertEquals(movie("tt1"), target(2, constrained = true))
        assertNull(target(3, constrained = true))
        assertEquals(movie("tt1"), target(8, constrained = false))
        assertNull(target(9, constrained = false))
    }

    private val episode = Video(
        id = "tt1:2:3", title = "", released = null, thumbnail = null, season = 2, episode = 3, overview = null
    )
}
