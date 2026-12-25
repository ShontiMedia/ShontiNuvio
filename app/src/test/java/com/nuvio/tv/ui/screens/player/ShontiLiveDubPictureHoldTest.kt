package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiLiveDubPictureHoldTest {
    private fun hold(
        syncOn: Boolean = true,
        dubbing: Boolean = true,
        alreadyHeld: Boolean = false,
        pictureShown: Boolean = true,
        pausedByViewer: Boolean = false,
        inBackground: Boolean = false,
    ) = shouldHoldPictureForLiveDub(syncOn, dubbing, alreadyHeld, pictureShown, pausedByViewer, inBackground)

    @Test
    fun `holds once the dub runs over a playing channel`() = assertTrue(hold())

    @Test
    fun `never without the setting or before the dub is connected`() {
        assertFalse(hold(syncOn = false))
        assertFalse(hold(dubbing = false))
        assertFalse(hold(pictureShown = false))
    }

    @Test
    fun `only once per opened channel`() = assertFalse(hold(alreadyHeld = true))

    @Test
    fun `leaves the viewer's own pause and the background alone`() {
        assertFalse(hold(pausedByViewer = true))
        assertFalse(hold(inBackground = true))
    }
}
