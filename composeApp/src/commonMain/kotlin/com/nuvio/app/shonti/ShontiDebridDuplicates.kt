package com.nuvio.app.shonti

/**
 * One active "Shonti Debrid" per add-on list (owner 2026-12-24): the one linked in the app.
 *
 * The site install and the app's own debrid link can each make a debrid AIOStreams instance with the same manifest name,
 * and the sources list then shows "Shonti Debrid" and "Shonti Debrid (2)". The other one is switched off, not removed,
 * so the viewer can bring it back in the add-ons screen. Same file in the TV app.
 */
internal object ShontiDebridDuplicates {
    private const val NAME = "Shonti Debrid"
    private val INSTANCE = Regex("(?i)/stremio/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})")

    /** What to switch [off] and [on], and the add-ons [handled] once, to remember for the next time. */
    data class Plan(val off: Set<String>, val on: Set<String>, val handled: Set<String>)

    /**
     * Nothing is switched off unless the [linked] instance is in [urls] and on, so the viewer never ends up without
     * debrid. Only another instance whose manifest name ([nameOf]) is exactly "Shonti Debrid" goes off: the Mobile and
     * 1080p Max ones, and any add-on whose name is not known yet, stay.
     *
     * Each one goes off once ([handled]): one the viewer switched on again stays on. An add-on that was off as the
     * extra and is the linked one now goes on again.
     */
    fun plan(
        urls: List<String>,
        linked: String?,
        handled: Set<String>,
        isEnabled: (String) -> Boolean,
        nameOf: (String) -> String?,
    ): Plan {
        val linkedId = linked?.let(::instanceOf) ?: return Plan(emptySet(), emptySet(), handled)
        val linkedUrls = urls.filter { instanceOf(it) == linkedId }
        // The linked one left the list (a site install replaced it): if it comes back, the choice is made anew.
        if (linkedUrls.isEmpty()) return Plan(emptySet(), emptySet(), emptySet())
        val on = linkedUrls.filter { !isEnabled(it) && it in handled }.toSet()
        if (linkedUrls.none { isEnabled(it) || it in on }) return Plan(emptySet(), emptySet(), handled)
        val extras = urls.filter { url ->
            val id = instanceOf(url)
            id != null && id != linkedId && nameOf(url)?.trim().equals(NAME, ignoreCase = true)
        }
        val off = extras.filter { isEnabled(it) && it !in handled }.toSet()
        return Plan(off, on, handled - linkedUrls.toSet() + extras)
    }

    private fun instanceOf(url: String): String? = INSTANCE.find(url)?.groupValues?.get(1)?.lowercase()
}
