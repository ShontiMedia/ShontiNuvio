package com.nuvio.tv.shonti

/**
 * One "Shonti Debrid" per add-on list (owner 2026-12-24): the one linked in the app stays.
 *
 * The site install and the app's own debrid link can each make a debrid AIOStreams instance with the same manifest name,
 * and the sources list then shows "Shonti Debrid" and "Shonti Debrid (2)". Same file in the phone app.
 */
object ShontiDebridDuplicates {
    private const val NAME = "Shonti Debrid"
    private val INSTANCE = Regex("(?i)/stremio/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})")

    /**
     * The add-ons to drop from [urls]. Nothing unless the [linked] instance is itself in the list and switched on
     * ([isEnabled]), so the viewer never ends up without debrid. Only another instance whose manifest name ([nameOf])
     * is exactly "Shonti Debrid" goes: the Mobile and 1080p Max ones, and any add-on whose name is not known yet, stay.
     */
    fun extras(
        urls: List<String>,
        linked: String?,
        isEnabled: (String) -> Boolean = { true },
        nameOf: (String) -> String?,
    ): Set<String> {
        val linkedId = linked?.let(::instanceOf) ?: return emptySet()
        if (urls.none { instanceOf(it) == linkedId && isEnabled(it) }) return emptySet()
        return urls.filter { url ->
            val id = instanceOf(url)
            id != null && id != linkedId && nameOf(url)?.trim().equals(NAME, ignoreCase = true)
        }.toSet()
    }

    private fun instanceOf(url: String): String? = INSTANCE.find(url)?.groupValues?.get(1)?.lowercase()
}
