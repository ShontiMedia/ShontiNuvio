package com.nuvio.tv.ui.reshaped.livetv

import android.view.KeyEvent

/*
 * Live TV in a right-to-left language (Hebrew): the whole screen is mirrored, as Android mirrors
 * everything else. The categories sit on the right, the channel names next to them, and the guide's
 * time runs from right to left (the later programmes further left), as Hebrew TV guides show it.
 * Compose mirrors rows and offsets by itself; what the guide places, draws or moves by hand, and
 * the ◀▶ keys, are mirrored here.
 */

/**
 * ◀▶ as the guide understands them (◀ = back in time / towards the categories): in a
 * right-to-left layout the two are swapped, since there earlier is on the right.
 */
internal fun KeyEvent.mirroredForRtl(rtl: Boolean): KeyEvent {
    if (!rtl) return this
    val swapped = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> KeyEvent.KEYCODE_DPAD_RIGHT
        KeyEvent.KEYCODE_DPAD_RIGHT -> KeyEvent.KEYCODE_DPAD_LEFT
        else -> return this
    }
    return KeyEvent(downTime, eventTime, action, swapped, repeatCount, metaState, deviceId, scanCode, flags, source)
}

/** The ◀▶ key that points towards the end of a row: ▶, or ◀ in a right-to-left layout. */
internal fun forwardDpadKey(rtl: Boolean): Int = if (rtl) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
