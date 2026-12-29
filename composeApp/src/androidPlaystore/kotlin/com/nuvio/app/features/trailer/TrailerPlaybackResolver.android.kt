package com.nuvio.app.features.trailer

actual object TrailerPlaybackResolver {
    actual suspend fun resolveFromYouTubeUrl(youtubeUrl: String): TrailerPlaybackSource? = null

    actual suspend fun resolveSingleUrlFromYouTubeUrl(youtubeUrl: String): String? = null

    actual suspend fun resolveAudioUrlFromYouTubeUrl(youtubeUrl: String, refusedUrl: String?): String? = null

    actual fun songWasRefused(): Boolean = false

    actual suspend fun captionTracksForYouTubeUrl(youtubeUrl: String): List<YouTubeCaptionTrack> = emptyList()
}
