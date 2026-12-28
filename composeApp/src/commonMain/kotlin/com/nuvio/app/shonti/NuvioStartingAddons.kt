package com.nuvio.app.shonti

/**
 * The add-ons Nuvio itself puts into a new account. The viewer did not choose them, so an account that holds nothing
 * else counts as empty and gets the Shonti build. Any other add-on makes the account the viewer's own.
 */
internal object NuvioStartingAddons {
    private val URLS = setOf(
        "https://v3-cinemeta.strem.io",
        "https://opensubtitles-v3.strem.io",
        "https://catalog.nuvio.tv",
    )

    fun contains(url: String): Boolean =
        url.trim().trimEnd('/').removeSuffix("/manifest.json").trimEnd('/').lowercase() in URLS

    /** Whether [urls] hold nothing the viewer added: only Nuvio's own add-ons and what the build wrote ([ours]). */
    fun nothingElse(urls: List<String>, ours: Collection<String>): Boolean =
        urls.all { it in ours || contains(it) }
}
