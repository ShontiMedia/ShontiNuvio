package com.nuvio.tv.data.repository

import com.nuvio.tv.data.remote.api.IntroHaterSegment
import com.nuvio.tv.data.remote.api.SkipDbSegment
import com.nuvio.tv.data.remote.api.SkipDbSegments

// The checks on IntroHater and SkipDB times follow ARVIO (ProdigyV21/ARVIO, Apache-2.0).

internal const val TMDB_KEYWORDS_TIMEOUT_MS = 5_000L

private const val GUESSED_INTRO_SECONDS = 90.0
private const val MIN_SEGMENT_SECONDS = 3.0
private const val MAX_INTRO_SECONDS = 180.0
private const val MAX_RECAP_SECONDS = 300.0
private const val MAX_OUTRO_SECONDS = 900.0

/**
 * Keeps the IntroHater times that are safe to skip. An intro of exactly 90 seconds is mostly a default
 * length rather than a measured one, and skipping a guess would jump over part of the episode.
 */
internal fun introHaterIntervals(segments: List<IntroHaterSegment>): List<SkipInterval> =
    segments.mapNotNull { segment ->
        val type = when (segment.label?.lowercase()) {
            "intro", "op" -> "intro"
            "recap" -> "recap"
            "outro", "credits", "ed" -> "outro"
            else -> return@mapNotNull null
        }
        val start = segment.start ?: return@mapNotNull null
        val end = segment.end ?: return@mapNotNull null
        val length = end - start
        val maxLength = when (type) {
            "intro" -> MAX_INTRO_SECONDS
            "recap" -> MAX_RECAP_SECONDS
            else -> MAX_OUTRO_SECONDS
        }
        val guessed = type == "intro" && length == GUESSED_INTRO_SECONDS
        // Written so that a NaN is refused too.
        if (!(start >= 0.0 && length >= MIN_SEGMENT_SECONDS && length <= maxLength) || guessed || (segment.votes ?: 0) < 0) {
            null
        } else {
            SkipInterval(startTime = start, endTime = end, type = type, provider = "introhater")
        }
    }.distinctBy { it.type }.sortedBy { it.startTime }

/** Shorter than any movie: trailers and an add-on's stand-in clips. */
internal const val SKIPDB_MIN_MOVIE_MS = 20 * 60_000L
private const val SKIPDB_MIN_CREDITS_MS = 5_000L
private const val SKIPDB_MAX_CREDITS_MS = 900_000L

/**
 * The credits SkipDB has for a file of this length. Times of a clearly longer or shorter cut are
 * dropped, since skipping on those could jump over the ending.
 */
internal fun skipDbCredits(segments: SkipDbSegments?, durationMs: Long): SkipInterval? {
    fun SkipDbSegment.fits() = match == "exact" || match == "shifted"
    val outro = segments?.outro?.takeIf { it.fits() } ?: return null
    val startMs = outro.startMs ?: return null
    if (startMs < durationMs / 2) return null
    // "preview" can be a scene inside the credits: then the skip stops where that scene starts.
    val sceneStartMs = segments.preview?.takeIf { it.fits() }?.startMs?.takeIf { it > startMs }
    // Credits without an end run to the end of the file.
    val endMs = minOf(outro.endMs ?: durationMs, sceneStartMs ?: durationMs, durationMs)
    if (endMs - startMs !in SKIPDB_MIN_CREDITS_MS..SKIPDB_MAX_CREDITS_MS) return null
    return SkipInterval(
        startTime = startMs / 1000.0,
        endTime = endMs / 1000.0,
        type = "movie-credits",
        provider = "skipdb"
    )
}
