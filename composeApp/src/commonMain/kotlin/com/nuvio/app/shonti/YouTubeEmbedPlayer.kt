package com.nuvio.app.shonti

/**
 * ShontiNuvio: plays a YouTube trailer in YouTube's own embedded player inside the app.
 *
 * Our in-app trailer player needs our own YouTube extraction, which YouTube blocks for a while
 * after 429s or bot checks (official Nuvio covers that with a private trailer server we don't have).
 * The embedded player is YouTube's own, so it keeps working meanwhile.
 */
internal expect object YouTubeEmbedPlayer {
    /** Opens the video; false when this platform has no embedded player (the caller opens the link). */
    fun open(videoId: String): Boolean
}

private val YOUTUBE_ID = Regex("^[A-Za-z0-9_-]{11}$")
private val YOUTUBE_ID_IN_URL = Regex("""(?:youtu\.be/|[?&]v=|/embed/|/shorts/|/live/)([A-Za-z0-9_-]{11})""")

/** The YouTube video id in a watch / youtu.be / embed / shorts link (or a bare id), or null. */
internal fun youTubeVideoIdFrom(urlOrId: String): String? {
    val text = urlOrId.trim()
    if (YOUTUBE_ID.matches(text)) return text
    if (!text.contains("youtu")) return null
    return YOUTUBE_ID_IN_URL.find(text)?.groupValues?.get(1)
}
