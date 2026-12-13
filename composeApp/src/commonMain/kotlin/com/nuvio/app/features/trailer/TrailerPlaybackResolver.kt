package com.nuvio.app.features.trailer

expect object TrailerPlaybackResolver {
    suspend fun resolveFromYouTubeUrl(youtubeUrl: String): TrailerPlaybackSource?

    /** One URL with video and audio together, for playing a YouTube video as a stream. */
    suspend fun resolveSingleUrlFromYouTubeUrl(youtubeUrl: String): String?

    /** ShontiNuvio music screen: the sound of a YouTube video only (null where the build has no extractor). */
    suspend fun resolveAudioUrlFromYouTubeUrl(youtubeUrl: String): String?

    /** ShontiNuvio: the caption tracks seen while resolving this video (empty where the build has no extractor). */
    suspend fun captionTracksForYouTubeUrl(youtubeUrl: String): List<YouTubeCaptionTrack>
}
