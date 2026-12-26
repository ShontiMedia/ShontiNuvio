package com.nuvio.tv.features.ilvod

import com.nuvio.tv.domain.model.AddonCatalogCollectionSource
import com.nuvio.tv.domain.model.CollectionSource
import com.nuvio.tv.shonti.heEn

/**
 * A genre of a channel's shows, as the channel itself files them.
 *
 * @param tags the channel's own words for it; a show with any of them belongs here.
 * @param pageId the channel's id of the genre's own page, where its show list does not name genres (mako).
 */
data class IlVodGenre(
    val id: String,
    private val he: String,
    private val en: String,
    val tags: Set<String> = emptySet(),
    val pageId: String? = null
) {
    val label: String get() = heEn(he, en)
}

/**
 * ShontiNuvio: genre tabs in the Israeli channels' folders. They are added when a folder opens, on the
 * device only: nothing changes in the account's folders. Checked 2026-12-26: Reshet 13 files every show,
 * Kan about half of its list, mako has a page per genre, Channel 14 (about 25 shows) has none.
 */
object IlVodGenres {
    private const val CATALOG_PREFIX = "ilvod_"

    private val byProvider: Map<String, List<IlVodGenre>> = mapOf(
        "keshet" to listOf(
            IlVodGenre("reality", "ריאליטי", "Reality", pageId = "4f9dbac980653210VgnVCM2000002a0c10acRCRD"),
            IlVodGenre("drama", "דרמה", "Drama", pageId = "05fcbac980653210VgnVCM2000002a0c10acRCRD"),
            IlVodGenre("comedy", "קומדיה", "Comedy", pageId = "fe2dbac980653210VgnVCM2000002a0c10acRCRD"),
            IlVodGenre("docu", "דוקו", "Documentary", pageId = "8e8abac980653210VgnVCM2000002a0c10acRCRD"),
            IlVodGenre("food", "בישול", "Cooking", pageId = "5d738481c9674210VgnVCM2000002a0c10acRCRD")
        ),
        "reshet" to listOf(
            IlVodGenre("reality", "ריאליטי", "Reality", setOf("ריאליטי", "דוקו-ריאליטי")),
            IlVodGenre("drama", "דרמה", "Drama", setOf("דרמה")),
            IlVodGenre("comedy", "קומדיה", "Comedy", setOf("קומדיה")),
            IlVodGenre("fun", "בידור", "Entertainment", setOf("בידור", "שעשועונים")),
            IlVodGenre("docu", "דוקו ותחקירים", "Documentary", setOf("דוקו ותחקירים", "דוקו-ריאליטי")),
            IlVodGenre("talk", "אירוח", "Talk shows", setOf("תכניות אירוח")),
            IlVodGenre("news", "אקטואליה", "Current affairs", setOf("אקטואליה", "תכניות אקטואליה", "חדשות 13")),
            IlVodGenre("food", "בישול", "Cooking", setOf("תוכניות אוכל"))
        ),
        "kan" to listOf(
            IlVodGenre("drama", "דרמה", "Drama", setOf("דרמה", "מתח", "פשע")),
            IlVodGenre("comedy", "קומדיה", "Comedy", setOf("קומדיה", "קומדיה וסאטירה")),
            IlVodGenre("docu", "דוקו", "Documentary", setOf("דוקו", "דוקומנטרי", "תעודה", "דוקו טבע")),
            IlVodGenre("reality", "דוקו ריאליטי", "Reality", setOf("דוקו ריאליטי")),
            IlVodGenre("music", "מוזיקה", "Music", setOf("מוזיקה", "מוסיקה")),
            IlVodGenre("food", "בישול", "Cooking", setOf("אוכל", "בישול"))
        ),
        "kankids" to listOf(
            IlVodGenre("little", "קטנטנים", "Little ones", setOf("קטנטנים")),
            IlVodGenre("youth", "ילדים ונוער", "Kids and youth", setOf("ילדים ונוער")),
            IlVodGenre("cartoon", "מצוירים", "Cartoons", setOf("מצוירים", "אנימציה")),
            IlVodGenre("comedy", "קומדיה", "Comedy", setOf("קומדיה"))
        )
    )

    fun of(providerId: String): List<IlVodGenre> = byProvider[providerId].orEmpty()

    /** "ilvod_keshet.drama" to the channel and its genre; the genre is null for the channel's whole catalog. */
    fun parseCatalogId(catalogId: String): Pair<String, IlVodGenre?>? {
        if (!catalogId.startsWith(CATALOG_PREFIX)) return null
        val rest = catalogId.removePrefix(CATALOG_PREFIX)
        val provider = rest.substringBefore('.')
        if ('.' !in rest) return provider to null
        val genre = of(provider).firstOrNull { it.id == rest.substringAfter('.') } ?: return null
        return provider to genre
    }

    /** The genre a folder's source stands for, or null when it is any other source. */
    fun genreOf(source: CollectionSource?): IlVodGenre? =
        (source as? AddonCatalogCollectionSource)?.takeIf { it.addonId == IlVodAddon.ADDON_ID }
            ?.let { parseCatalogId(it.catalogId)?.second }

    /** A source per genre of the channels whose whole catalog [sources] has, in their order. */
    fun sourcesFor(sources: List<CollectionSource>): List<AddonCatalogCollectionSource> =
        sources.filterIsInstance<AddonCatalogCollectionSource>()
            .filter { it.addonId == IlVodAddon.ADDON_ID && it.genre.isNullOrBlank() }
            // Two channels in one folder would show each genre twice under the same name.
            .singleOrNull()
            ?.let { whole ->
                val (provider, genre) = parseCatalogId(whole.catalogId) ?: return emptyList()
                if (genre != null) return emptyList()
                of(provider).map { whole.copy(catalogId = "$CATALOG_PREFIX$provider.${it.id}") }
            }.orEmpty()
}
