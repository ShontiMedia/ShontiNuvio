package com.nuvio.tv.features.telegram

import java.security.MessageDigest

/**
 * Who may read files from [TelegramStreamingProxy]. 127.0.0.1 is open to every app on the device and file ids are
 * short numbers, so every link holds [key], which is new each time the app starts. It is part of the path and not
 * a header, because the link is also handed to external players and to the seek-bar pictures.
 */
internal class TelegramFileAccess(private val key: String) {

    fun path(fileId: Int): String = "/$key/file/$fileId"

    fun allows(given: String?): Boolean =
        given != null && key.isNotEmpty() && MessageDigest.isEqual(given.toByteArray(), key.toByteArray())

    companion object {
        const val KEY = "key"
        const val FILE_ID = "fileId"
        const val ROUTE = "/{$KEY}/file/{$FILE_ID}"
    }
}
