package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Subtitles on rewind (idea from Notflix, DaoeZ/notflix, GPL-3.0; 2026-12-18): with subtitles off, a short jump
 * back turns on a subtitle in the viewer's language until playback is past the point the jump started from.
 *
 * Shonti: most Hebrew subtitles come from add-ons (our AI subtitles, Ktuvit, ...), not from the file, so when the
 * file has no track in the viewer's language the first matching add-on subtitle is used instead.
 */
internal object RewindSubtitleRules {
    /** Longer jumps are going back to a scene, not to a line that was missed. */
    const val MAX_REWIND_MS = 60_000L
    const val MIN_REWIND_MS = 2_000L
    /** Kept on a little past the starting point so the missed line ends on screen. */
    const val TAIL_MS = 3_000L

    fun isShortRewind(fromMs: Long, toMs: Long): Boolean = (fromMs - toMs) in MIN_REWIND_MS..MAX_REWIND_MS

    /** The first full (not forced) track in the first language that has one. */
    fun pickTrack(tracks: List<TrackInfo>, languages: List<String>): Int? {
        for (language in languages) {
            if (language.isBlank() || PlayerSubtitleUtils.normalizeLanguageCode(language) == "none") continue
            tracks.firstOrNull { !it.isForced && PlayerSubtitleUtils.matchesLanguageCode(it.language, language) }
                ?.let { return it.index }
        }
        return null
    }

    /** The first add-on subtitle in the first language that has one (search and rating rows are not subtitles). */
    fun pickAddonSubtitle(subtitles: List<Subtitle>, languages: List<String>): Subtitle? {
        val real = subtitles.filter { !ShontiSubtitleSearch.isSearch(it) && !ShontiSubtitleRating.isRating(it) }
        for (language in languages) {
            if (language.isBlank() || PlayerSubtitleUtils.normalizeLanguageCode(language) == "none") continue
            real.firstOrNull { PlayerSubtitleUtils.matchesLanguageCode(it.lang, language) }?.let { return it }
        }
        return null
    }
}

/** Called before a user seek; turns subtitles on for a short rewind when the setting asks for it. */
internal fun PlayerRuntimeController.maybeShowSubtitlesOnRewind(fromMs: Long, toMs: Long) {
    val state = _uiState.value
    if (!state.subtitleStyle.subtitlesOnRewind || !RewindSubtitleRules.isShortRewind(fromMs, toMs)) return
    val until = fromMs + RewindSubtitleRules.TAIL_MS
    if (rewindSubtitleActive) {
        rewindSubtitleUntilMs = maxOf(rewindSubtitleUntilMs, until)
        return
    }
    if (state.selectedSubtitleTrackIndex >= 0 || state.selectedAddonSubtitle != null) return
    if (state.serverSubtitleTracks.isNotEmpty() || hasBurnedInServerSubtitle) return
    val style = state.subtitleStyle
    val audioLanguage = state.audioTracks.getOrNull(state.selectedAudioTrackIndex)?.language
    val languages = listOfNotNull(
        style.preferredLanguage, style.secondaryPreferredLanguage, audioLanguage, Locale.getDefault().language
    )
    val trackIndex = RewindSubtitleRules.pickTrack(state.subtitleTracks, languages)
    val addonSubtitle = if (trackIndex == null) {
        RewindSubtitleRules.pickAddonSubtitle(state.addonSubtitles, languages) ?: return
    } else {
        null
    }
    if (trackIndex != null) {
        selectSubtitleTrack(trackIndex)
    } else if (addonSubtitle != null) {
        selectAddonSubtitle(addonSubtitle)
    }
    rewindSubtitleActive = true
    rewindSubtitleTrackIndex = trackIndex
    rewindSubtitleAddonUrl = addonSubtitle?.url
    rewindSubtitleUntilMs = until
    rewindSubtitleJob?.cancel()
    rewindSubtitleJob = scope.launch {
        while (isActive) {
            delay(500)
            val position = currentPlaybackPositionMs() ?: continue
            if (position >= rewindSubtitleUntilMs) break
        }
        // Only undo our own choice: a subtitle the user picked meanwhile stays.
        val now = _uiState.value
        val stillOurs = when {
            rewindSubtitleTrackIndex != null ->
                now.selectedSubtitleTrackIndex == rewindSubtitleTrackIndex && now.selectedAddonSubtitle == null
            rewindSubtitleAddonUrl != null -> now.selectedAddonSubtitle?.url == rewindSubtitleAddonUrl
            else -> false
        }
        if (rewindSubtitleActive && stillOurs) disableSubtitles()
        rewindSubtitleActive = false
        rewindSubtitleTrackIndex = null
        rewindSubtitleAddonUrl = null
    }
}

/** A subtitle choice by the user (or a new stream) ends the temporary subtitles without undoing anything. */
internal fun PlayerRuntimeController.forgetRewindSubtitles() {
    rewindSubtitleJob?.cancel()
    rewindSubtitleJob = null
    rewindSubtitleActive = false
    rewindSubtitleTrackIndex = null
    rewindSubtitleAddonUrl = null
}
