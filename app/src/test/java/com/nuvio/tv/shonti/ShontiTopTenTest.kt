package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShontiTopTenTest {
    private fun item(n: Int, poster: String?, raw: String? = null) = MetaPreview(
        id = "tt$n", type = ContentType.SERIES, name = "Title $n", poster = poster, posterShape = PosterShape.POSTER,
        background = null, logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList(),
        rawPosterUrl = raw
    )

    private fun row(items: List<MetaPreview>, catalogId: String = "shonti.netflix-top10.series") = CatalogRow(
        addonId = "aio-metadata", addonName = "Shonti-Data", addonBaseUrl = "https://example.test",
        catalogId = catalogId, catalogName = "Top 10", type = ContentType.SERIES, items = items
    )

    private fun ours(place: Int) = "https://shonti-nuvio.dev/api/public/posters/series/tt$place.jpg?d=10&t=ha&r=62&y=2024&k=$place&s=e3a8"
    private fun places(row: CatalogRow) = row.items.indices.map { ShontiTopTen.placeIn(row, it) }

    @Test
    fun `a missing title leaves its place out instead of moving the others`() {
        val expected = listOf(10, 9, 8, 6, 5, 4, 3, 2, 1)
        assertEquals(expected, places(row(expected.map { item(it, ours(it)) })))
    }

    @Test
    fun `other posters still count down when all ten are there`() {
        assertEquals((10 downTo 1).toList(), places(row((1..10).map { item(it, "https://example.test/$it.jpg") })))
        assertEquals(List(9) { null }, places(row((1..9).map { item(it, null) })))
    }

    @Test
    fun `our poster kept behind another one still gives the place`() {
        assertEquals(listOf(4), places(row(listOf(item(1, "https://example.test/a.jpg", raw = ours(4))))))
    }

    @Test
    fun `only top 10 rows and real titles have a place`() {
        assertNull(ShontiTopTen.placeIn(row(listOf(item(3, ours(3))), catalogId = "tmdb.trending"), 0))
        assertNull(ShontiTopTen.placeIn(row(listOf(item(3, ours(3)).copy(id = "__placeholder_0"))), 0))
        assertNull(ShontiTopTen.placeFromPoster("https://example.test/a.jpg?k=3"))
        assertNull(ShontiTopTen.placeFromPoster("https://shonti-nuvio.dev/api/public/posters/movie/tt1.jpg?k=42"))
    }
}
