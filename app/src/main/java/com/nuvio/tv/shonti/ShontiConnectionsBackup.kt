package com.nuvio.tv.shonti

import com.google.gson.JsonObject
import java.security.MessageDigest

/**
 * The rules of the connections backup ([ShontiAccountInstaller]) for the slots that hold one text value.
 *
 * "Off" slots were disconnected on this TV: empty on purpose, not a new device to fill. "Gone" marks ([mark]) name the
 * values that were disconnected: old copies of them leave the backup, a newer link from another device stays in it.
 */
internal object ShontiConnectionsBackup {
    const val DEBRID = "shonti_debrid"
    const val GEMINI = "gemini_token"
    private val SLOTS = listOf(DEBRID, GEMINI)

    /** Names a value without keeping it. */
    fun mark(slot: String, value: String): String =
        slot + ":" + MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    /** What to fill an empty [slot] of this TV with; null when it holds something or was disconnected. */
    fun toRestore(backup: JsonObject, slot: String, current: String?, off: Set<String>, gone: Set<String>): String? =
        if (current != null || slot in off) null else text(backup, slot)?.takeIf { mark(slot, it) !in gone }

    /** [backup] without the disconnected values; the same object when it holds none. */
    fun without(backup: JsonObject, gone: Set<String>): JsonObject {
        val stale = SLOTS.filter { slot -> text(backup, slot)?.let { mark(slot, it) in gone } == true }
        return if (stale.isEmpty()) backup else backup.deepCopy().apply { stale.forEach { remove(it) } }
    }

    fun text(backup: JsonObject, name: String): String? =
        backup.get(name)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
}
