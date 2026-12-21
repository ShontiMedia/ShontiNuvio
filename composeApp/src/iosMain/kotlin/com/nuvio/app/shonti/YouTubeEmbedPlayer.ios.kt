package com.nuvio.app.shonti

internal actual object YouTubeEmbedPlayer {
    // iPhone: the link opens in the YouTube app (or Safari), which plays it fine.
    actual fun open(videoId: String): Boolean = false
}
