package com.nuvio.tv.ui.screens.player

// Ported from Notflix (DaoeZ/notflix, GPL-3.0), 2026-12-18.

import android.text.Spanned
import android.text.SpannableStringBuilder
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.text.TextOutput

/**
 * Strips leftover ASS override tags and translator comments wrapped in curly braces
 * (e.g. `{comment}`, `\{comment\}`, `{\an8}`) from rendered subtitle cues without dropping
 * the surrounding dialogue text. Styled cues keep their spans (italics, colours).
 */
internal object SubtitleBraceCommentSanitizer {
    private val braceBlock = Regex("""\\?\{[^}\r\n]*\\?\}[ \t]*""")

    fun sanitizeCues(cues: List<Cue>): List<Cue> = cues.mapNotNull(::sanitizeCue)

    fun sanitizeCue(cue: Cue): Cue? {
        val text = cue.text ?: return cue
        val plain = text.toString()
        if ('{' !in plain) return cue
        val ranges = removalRanges(plain) ?: return null
        if (ranges.isEmpty()) return cue
        val cleaned: CharSequence = if (text is Spanned) {
            SpannableStringBuilder(text).apply { ranges.asReversed().forEach { delete(it.first, it.last + 1) } }
        } else {
            removeRanges(plain, ranges)
        }
        return cue.buildUpon().setText(cleaned).build()
    }

    internal fun stripBraceComments(text: String): String? {
        if ('{' !in text) return text
        val ranges = removalRanges(text) ?: return null
        return removeRanges(text, ranges)
    }

    internal fun removeRanges(text: String, ranges: List<IntRange>): String =
        StringBuilder(text).apply { ranges.asReversed().forEach { delete(it.first, it.last + 1) } }.toString()

    /**
     * Ascending, non-overlapping index ranges to delete so that brace blocks, trailing whitespace
     * and lines left empty disappear; null when nothing but blank text would remain.
     */
    internal fun removalRanges(text: String): List<IntRange>? {
        val keep = BooleanArray(text.length) { true }
        braceBlock.findAll(text).forEach { m -> for (i in m.range) keep[i] = false }
        var hasContent = false
        var lineStart = 0
        while (lineStart <= text.length) {
            val newline = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            var end = newline
            while (end > lineStart && (!keep[end - 1] || text[end - 1].isWhitespace())) {
                keep[end - 1] = false
                end--
            }
            val blank = (lineStart until end).none { keep[it] && !text[it].isWhitespace() }
            if (newline < text.length) keep[newline] = false
            if (blank) {
                for (i in lineStart until end) keep[i] = false
            } else {
                // One line break between real lines, whatever blank lines sat between them.
                if (hasContent) keep[lineStart - 1] = true
                hasContent = true
            }
            lineStart = newline + 1
        }
        if (!hasContent) return null
        val ranges = mutableListOf<IntRange>()
        var i = 0
        while (i < text.length) {
            if (keep[i]) { i++; continue }
            val start = i
            while (i < text.length && !keep[i]) i++
            ranges += start until i
        }
        return ranges
    }
}

internal class BraceCommentSanitizingTextOutput(
    private val delegate: TextOutput
) : TextOutput {
    override fun onCues(cueGroup: CueGroup) {
        delegate.onCues(
            CueGroup(SubtitleBraceCommentSanitizer.sanitizeCues(cueGroup.cues), cueGroup.presentationTimeUs)
        )
    }

    @Suppress("DEPRECATION")
    @Deprecated("Uses the deprecated Media3 callback for text outputs.")
    override fun onCues(cues: List<Cue>) {
        delegate.onCues(SubtitleBraceCommentSanitizer.sanitizeCues(cues))
    }
}
