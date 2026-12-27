package com.nuvio.tv.shonti

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview

/**
 * The place of a title in our Netflix top 10 rows (`shonti.netflix-top10.movie|series`). The rows count down, place 10
 * first, and a title without a match is left out, so the position in the row is not the place. Our poster links carry
 * it (`k=`, made with the poster); without one it is known only when all ten titles are there.
 */
object ShontiTopTen {
    private const val CATALOG_PREFIX = "shonti.netflix-top10."
    private const val POSTER_PATH = "/api/public/posters/"
    private const val SIZE = 10

    fun isTopTen(catalogId: String): Boolean = catalogId.startsWith(CATALOG_PREFIX)

    /** The place (1 to 10) of the title at [index] of [row], or null when the row is no top 10 or the place is not known. */
    fun placeIn(row: CatalogRow, index: Int): Int? {
        if (!isTopTen(row.catalogId)) return null
        val item = row.items.getOrNull(index) ?: return null
        if (item.id.startsWith("__placeholder_")) return null
        return placeFromPosters(item) ?: (SIZE - index).takeIf { row.items.size == SIZE }
    }

    // A poster service of the viewer's own replaces the poster and keeps ours as the raw one.
    private fun placeFromPosters(item: MetaPreview): Int? =
        sequenceOf(item.poster, item.rawPosterUrl).filterNotNull().firstNotNullOfOrNull(::placeFromPoster)

    internal fun placeFromPoster(url: String): Int? {
        if (POSTER_PATH !in url) return null
        return url.substringAfter('?', "").split('&')
            .firstOrNull { it.startsWith("k=") }
            ?.removePrefix("k=")?.toIntOrNull()
            ?.takeIf { it in 1..SIZE }
    }
}
