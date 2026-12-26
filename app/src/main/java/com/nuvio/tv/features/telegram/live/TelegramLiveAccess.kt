package com.nuvio.tv.features.telegram.live

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Who may use [TelegramLiveServer]. 127.0.0.1 is open to every app on the device, so requests must show [key],
 * which only this app knows.
 *
 * Live TV keeps favourites by channel link, so the key is not part of that link: the player sends it as a header.
 * Photos get a key of their own in the link, since the Android TV home screen may load them. Segment links hold the
 * session's random id, which only the channel's playlist gives.
 */
internal class TelegramLiveAccess(private val key: String) {

    val headers: Map<String, String> get() = mapOf(HEADER to key)

    /** Query of the channel list's link, which is made fresh on this device and never saved. */
    val listQuery: String get() = "$QUERY=$key"

    fun photoQuery(chatId: Long): String = "$QUERY=${photoKey(chatId)}"

    fun allowsList(query: String?): Boolean = matches(query, key)

    fun allowsChannel(header: String?): Boolean = matches(header, key)

    fun allowsPhoto(chatId: Long, query: String?): Boolean = matches(query, photoKey(chatId))

    private fun photoKey(chatId: Long): String =
        MessageDigest.getInstance("SHA-256").digest("$key/photo/$chatId".toByteArray()).hex().take(32)

    private fun matches(given: String?, expected: String): Boolean =
        given != null && key.isNotEmpty() && MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())

    companion object {
        const val HEADER = "X-Shonti-Live"
        const val QUERY = "k"

        fun newKey(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.hex()

        private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
    }
}
