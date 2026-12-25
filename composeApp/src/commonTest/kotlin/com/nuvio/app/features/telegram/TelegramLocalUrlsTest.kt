package com.nuvio.app.features.telegram

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TelegramLocalUrlsTest {
    @Test
    fun onlyFilesFromOurOwnServerShareADownload() {
        assertTrue(TelegramLocalUrls.isFile(TelegramLocalUrls.fileUrl(37_886, 12, "AgAD-remote", "launch")))
        assertTrue(TelegramLocalUrls.isFile(TelegramLocalUrls.fileUrl(37_886, 12, "", "launch")))
        assertFalse(TelegramLocalUrls.isFile("http://127.0.0.1:37886/tglive/1/index.m3u8"))
        assertFalse(TelegramLocalUrls.isFile("https://example.com/file/12"))
        assertFalse(TelegramLocalUrls.isFile("file:///movies/file/12"))
    }
}
