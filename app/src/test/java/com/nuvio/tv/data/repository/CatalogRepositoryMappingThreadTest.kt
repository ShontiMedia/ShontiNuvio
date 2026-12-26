package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.CatalogResponseDto
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Response
import java.util.concurrent.Executors

class CatalogRepositoryMappingThreadTest {

    @Test
    fun `a catalog row is converted on the mapping dispatcher and delivered on the caller's thread`() {
        val response = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
            .adapter(CatalogResponseDto::class.java)
            .fromJson(
                """{"metas":[{"id":"tt1","type":"movie","name":"A movie","trailers":[
                    {"source":"yt1","type":"Trailer"},{"source":"yt1","type":"Clip"},
                    {"url":"https://example.com/t.mp4","type":"Trailer"}]}]}"""
            )!!
        val api = mockk<AddonApi>()
        coEvery { api.getCatalog(any()) } returns Response.success(response)
        // Read between the response and the conversion, so it shows which thread the conversion runs on.
        var conversionThread: Thread? = null
        val preferences = mockk<LayoutPreferenceDataStore> {
            every { customPosterUrlPattern } returns flow {
                conversionThread = Thread.currentThread()
                emit("")
            }
            every { customPosterEnabledScreens } returns flowOf(emptySet())
        }
        lateinit var mappingThread: Thread
        val executor = Executors.newSingleThreadExecutor { task -> Thread(task).also { mappingThread = it } }
        try {
            val repository = CatalogRepositoryImpl(
                context = mockk<Context>(relaxed = true),
                api = api,
                layoutPreferenceDataStore = preferences,
                serverCatalog = mockk(relaxed = true),
                elapsedRealtimeMs = { 1_000L },
                mappingDispatcher = executor.asCoroutineDispatcher()
            )
            val caller = Thread.currentThread()
            var deliveredOn: Thread? = null
            val result = runBlocking {
                repository.getCatalog(
                    addonBaseUrl = "https://example.com",
                    addonId = "addon",
                    addonName = "Addon",
                    catalogId = "top",
                    catalogName = "Top",
                    type = "movie"
                ).last().also { deliveredOn = Thread.currentThread() }
            } as NetworkResult.Success

            assertEquals(mappingThread, conversionThread)
            assertEquals(caller, deliveredOn)
            val item = result.data.items.single()
            assertEquals(3, item.trailers.size)
            assertEquals(listOf("yt1"), item.trailerYtIds)
            assertEquals(listOf("https://example.com/t.mp4"), item.trailerUrls)
        } finally {
            executor.shutdownNow()
        }
    }
}
