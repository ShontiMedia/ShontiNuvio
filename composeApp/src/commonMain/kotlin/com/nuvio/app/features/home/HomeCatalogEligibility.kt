package com.nuvio.app.features.home

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.canBeRequestedWith
import com.nuvio.app.features.addons.isSearchOnlyCatalog
import com.nuvio.app.features.addons.requiredGenreDefault

/**
 * Whether the catalog belongs on Home. Search-only catalogs never do. An explicit `showInHome`
 * is honored; otherwise a catalog is shown only when Home can request it without user input.
 */
internal fun AddonCatalog.shouldShowOnHome(): Boolean {
    if (isSearchOnlyCatalog()) return false
    showInHome?.let { return it }
    return canBeRequestedWith(requiredGenreDefault())
}

// ShontiNuvio: the hero (big rotating banner) follows the TV app. Live channel catalogs never feed it, and with no
// own pick it shows what is trending: our "🔥 טרנדי השבוע" catalogs first (the TV hero's synced pick), then TMDB
// trending, then any trending catalog (TV HomeViewModel.trendingHeroCatalogKeys).
private val LIVE_HERO_TYPES = setOf("tv", "channel", "channels", "live", "events")

internal fun isLiveHeroType(type: String?): Boolean =
    type != null && type.trim().lowercase() in LIVE_HERO_TYPES

internal fun HomeCatalogDefinition.canFeedHero(): Boolean = !isLiveHeroType(type)

private val SHONTI_TRENDING_RE = Regex("(^|[._])shonti_trending$", RegexOption.IGNORE_CASE)
private val PREFERRED_TRENDING_IDS = listOf("tmdb.trending_movie", "tmdb.trending_series")

/** Up to [limit] trending catalogs for the hero, movies before series inside each tier. */
internal fun trendingHeroDefinitions(definitions: List<HomeCatalogDefinition>, limit: Int): List<HomeCatalogDefinition> {
    val candidates = definitions
        .filter { it.canFeedHero() && it.catalogId.contains("trending", ignoreCase = true) }
        .filter { it.type.equals("movie", ignoreCase = true) || it.type.equals("series", ignoreCase = true) }
    fun tier(match: (HomeCatalogDefinition) -> Boolean) = candidates
        .filter(match)
        .distinctBy { it.type.lowercase() }
        .sortedBy { if (it.type.equals("movie", ignoreCase = true)) 0 else 1 }
    val ours = tier { SHONTI_TRENDING_RE.containsMatchIn(it.catalogId) }
    val tmdb = tier { def -> PREFERRED_TRENDING_IDS.any { it.equals(def.catalogId, ignoreCase = true) } }
    return ours.ifEmpty { tmdb }.ifEmpty { candidates }.take(limit)
}
