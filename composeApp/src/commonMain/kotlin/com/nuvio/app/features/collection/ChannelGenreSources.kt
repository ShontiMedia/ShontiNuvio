package com.nuvio.app.features.collection

import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.shonti.heEn

/** Our add-on with the Israeli channels' own shows ("ערוצי ישראל"). */
private const val ISRAELI_CHANNELS_ADDON = "org.shonti.ilvod"

/**
 * Shonti (like the TV's IlVodGenres): a row per genre of the Israeli channel whose whole catalog these sources have,
 * in the order the add-on lists its genres. Added when a folder opens; nothing changes in the account's folders.
 */
internal fun List<CollectionSource>.channelGenreSources(addons: List<ManagedAddon>): List<CollectionSource> {
    val channel = mapNotNull { source -> source.addonCatalogSource()?.let { source to it } }
        .filter { (_, catalog) -> catalog.addonId == ISRAELI_CHANNELS_ADDON }
        // Two channels in one folder would show each genre twice under the same name.
        .singleOrNull()
        ?.takeIf { (_, catalog) -> catalog.genre == null }
        ?: return emptyList()
    return addons.findCollectionCatalog(channel.second)?.catalog?.extra
        ?.firstOrNull { it.name.equals("genre", ignoreCase = true) }
        ?.options.orEmpty()
        .map { channel.first.copy(genre = it, title = null) }
}

/** The add-on names its genres in Hebrew. */
internal fun channelGenreLabel(genre: String): String = heEn(genre, ENGLISH[genre] ?: genre)

private val ENGLISH = mapOf(
    "ריאליטי" to "Reality",
    "דרמה" to "Drama",
    "קומדיה" to "Comedy",
    "בידור" to "Entertainment",
    "דוקו" to "Documentary",
    "דוקו ותחקירים" to "Documentary",
    "דוקו ריאליטי" to "Reality",
    "אירוח" to "Talk shows",
    "אקטואליה" to "Current affairs",
    "מוזיקה" to "Music",
    "בישול" to "Cooking",
    "קטנטנים" to "Little ones",
    "ילדים ונוער" to "Kids and youth",
    "מצוירים" to "Cartoons",
)
