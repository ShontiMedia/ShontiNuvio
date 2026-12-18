package com.nuvio.tv.shonti

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.nuvio.tv.ui.screens.player.isHdrVideo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShontiHdrReleaseTest {
    private fun video(mime: String, transfer: Int? = null) = Format.Builder()
        .setSampleMimeType(mime)
        .apply { if (transfer != null) setColorInfo(ColorInfo.Builder().setColorTransfer(transfer).build()) }
        .build()

    @Test
    fun `Dolby Vision and HDR are released on leaving the app, SDR is not`() {
        assertTrue(isHdrVideo(video(MimeTypes.VIDEO_DOLBY_VISION)))
        assertTrue(isHdrVideo(video(MimeTypes.VIDEO_H265, C.COLOR_TRANSFER_ST2084)))
        assertTrue(isHdrVideo(video(MimeTypes.VIDEO_H265, C.COLOR_TRANSFER_HLG)))
        assertFalse(isHdrVideo(video(MimeTypes.VIDEO_H265, C.COLOR_TRANSFER_SDR)))
        assertFalse(isHdrVideo(video(MimeTypes.VIDEO_H264)))
        assertFalse(isHdrVideo(null))
    }
}
