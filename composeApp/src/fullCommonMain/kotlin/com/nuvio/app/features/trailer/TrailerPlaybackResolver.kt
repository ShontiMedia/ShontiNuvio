package com.nuvio.app.features.trailer

actual object TrailerPlaybackResolver {
    private val extractor by lazy { InAppYouTubeExtractor() }

    actual suspend fun resolveFromYouTubeUrl(youtubeUrl: String): TrailerPlaybackSource? {
        if (youtubeUrl.isBlank()) return null
        return extractor.extractPlaybackSource(youtubeUrl)
    }

    actual suspend fun resolveSingleUrlFromYouTubeUrl(youtubeUrl: String): String? {
        if (youtubeUrl.isBlank()) return null
        return extractor.extractSingleUrl(youtubeUrl)
    }

    actual suspend fun resolveAudioUrlFromYouTubeUrl(youtubeUrl: String, refusedUrl: String?): String? {
        if (youtubeUrl.isBlank()) return null
        return extractor.extractAudioUrl(youtubeUrl, refusedUrl)
    }

    actual fun songWasRefused(): Boolean = extractor.songWasRefused

    actual suspend fun captionTracksForYouTubeUrl(youtubeUrl: String): List<YouTubeCaptionTrack> {
        if (youtubeUrl.isBlank()) return emptyList()
        return extractor.captionTracks(youtubeUrl)
    }
}
