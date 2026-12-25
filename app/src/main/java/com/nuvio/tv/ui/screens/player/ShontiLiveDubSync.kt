package com.nuvio.tv.ui.screens.player

import kotlin.math.abs

/**
 * Lines the live dub up with the picture. The dub hears the channel through a silent copy that usually runs some
 * seconds ahead of the picture (about 6 on the living-room box, 2026-12-25), and the translation takes about 4 more.
 * So the voice can come before the speech on screen as well as after it, differently on every channel: the lead is
 * measured, not guessed.
 */
internal object ShontiLiveDubSync {
    /** From speech in the copy to its Hebrew voice, measured 3 to 5 seconds. */
    const val TRANSLATION_MS = 4_000L
    /** Corrections smaller than this are not worth a gap in the voice or a stop of the picture. */
    const val STEP_MS = 700L
    const val MAX_VOICE_DELAY_MS = 20_000L
    const val MAX_HOLD_MS = 12_000L
    private const val MIN_LEAD_MS = -20_000L
    private const val MAX_LEAD_MS = 60_000L
    /** Two readings this close in a row count as a measurement. */
    private const val STEADY_MS = 500L
    /** A TS clock (33 bits at 90 kHz) starts over after this long. */
    private const val TS_CLOCK_MS = 95_443_717L

    /** How far the copy is ahead of the picture, both on the broadcast's own clock; null when that makes no sense. */
    fun lead(copyClockMs: Long, pictureClockMs: Long): Long? {
        val raw = copyClockMs - pictureClockMs
        return listOf(raw, raw - TS_CLOCK_MS, raw + TS_CLOCK_MS).firstOrNull { it in MIN_LEAD_MS..MAX_LEAD_MS }
    }

    /** One reading alone can fall on a break in the broadcast's clock (an ad), so it must repeat. */
    fun isSteady(previousMs: Long?, nowMs: Long): Boolean = previousMs != null && abs(nowMs - previousMs) <= STEADY_MS

    fun voiceDelayMs(leadMs: Long, trimSeconds: Int): Long =
        (leadMs - TRANSLATION_MS + trimSeconds * 1_000L).coerceIn(0L, MAX_VOICE_DELAY_MS)

    /** How long to stop the picture where the voice would come after it; 0 when it's close enough or comes first. */
    fun pictureHoldMs(leadMs: Long, trimSeconds: Int): Long =
        (TRANSLATION_MS - leadMs - trimSeconds * 1_000L).coerceAtMost(MAX_HOLD_MS).takeIf { it >= STEP_MS } ?: 0L
}
