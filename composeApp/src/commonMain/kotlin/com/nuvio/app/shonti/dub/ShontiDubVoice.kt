package com.nuvio.app.shonti.dub

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal enum class ShontiDubGender(val modelId: Long) { UNKNOWN(0), MAN(1), WOMAN(2) }

/** BlueV3's own voices (MIT; made from LibriTTS-R speakers, CC BY 4.0). No actor's voice is copied. */
internal enum class ShontiDubVoice(val id: String, val he: String, val en: String, val gender: ShontiDubGender) {
    NOA("noa", "נועה", "Noa", ShontiDubGender.WOMAN),
    MAYA("maya", "מאיה", "Maya", ShontiDubGender.WOMAN),
    SHIRA("shira", "שירה", "Shira", ShontiDubGender.WOMAN),
    TAMAR("tamar", "תמר", "Tamar", ShontiDubGender.WOMAN),
    YAEL("yael", "יעל", "Yael", ShontiDubGender.WOMAN),
    SARA("sara", "שרה", "Sara", ShontiDubGender.WOMAN),
    LILY("lily", "לילי", "Lily", ShontiDubGender.WOMAN),
    EMMA("emma", "אמה", "Emma", ShontiDubGender.WOMAN),
    DANIEL("daniel", "דניאל", "Daniel", ShontiDubGender.MAN),
    ADAM("adam", "אדם", "Adam", ShontiDubGender.MAN),
    ARIEL("ariel", "אריאל", "Ariel", ShontiDubGender.MAN),
    DAVID("david", "דוד", "David", ShontiDubGender.MAN),
    ETHAN("ethan", "איתן", "Ethan", ShontiDubGender.MAN),
    JONATHAN("jonathan", "יונתן", "Jonathan", ShontiDubGender.MAN),
    MICHAEL("michael", "מיכאל", "Michael", ShontiDubGender.MAN);

    companion object {
        val women get() = entries.filter { it.gender == ShontiDubGender.WOMAN }
        val men get() = entries.filter { it.gender == ShontiDubGender.MAN }
    }
}

/** A voice file: two style tensors, [1, 50, 256] and [1, 8, 16], and its natural Hebrew pace. */
internal class ShontiDubStyle(val speech: FloatArray, val duration: FloatArray, val pace: Float) {
    companion object {
        fun parse(text: String): ShontiDubStyle {
            val root = Json.parseToJsonElement(text).jsonObject
            fun tensor(key: String): FloatArray {
                val values = ArrayList<Float>()
                fun walk(element: JsonElement) {
                    if (element is JsonArray) element.forEach(::walk) else values += element.jsonPrimitive.float
                }
                walk(root.getValue(key).jsonObject.getValue("data").jsonArray)
                return values.toFloatArray()
            }
            val pace = (root["speed_scale"] as? JsonObject)?.get("he")?.jsonPrimitive?.float ?: 1f
            val style = ShontiDubStyle(tensor("style_ttl"), tensor("style_dp"), pace)
            require(style.speech.size == 50 * 256 && style.duration.size == 8 * 16) { "Unexpected voice file" }
            return style
        }
    }
}

/** Sounds (IPA) to the ids BlueV3 was trained on, wrapped in its Hebrew tag. */
internal object ShontiDubTokens {
    private const val SYMBOLS =
        "_^$ !'(),-.:;?abcdefhijklmnopqrstuvwxyz\u00e6\u00e7\u00f0\u00f8\u0127\u014b\u0153\u01c0\u01c1"
    private val more = mapOf(
        '\u0261' to 66, '\u0281' to 94, '\u0283' to 96, '\u0292' to 108, '\u0294' to 109, '\u0295' to 110,
        '\u02c8' to 120, '\u02cc' to 121, '\u02d0' to 122, '\u03c7' to 127, '"' to 150, '\u2026' to 195,
        '\u02a4' to 182, '\u02a7' to 184, '\u02a3' to 244, '/' to 200, '<' to 255, '>' to 48,
    )
    private val spaces = Regex("\\s+")
    private val terminal = Regex("[.!?;:,'\")\\]}\u2026\u00bb]$")

    fun normalize(ipa: String): String {
        var text = ipa.trim()
            .replace('\u201c', '"').replace('\u201d', '"').replace('\u2018', '\'').replace('\u2019', '\'')
            .replace('\u2013', '-').replace('\u2014', '-').replace('\u2011', '-')
            .replace(Regex("[_\\[\\]|^$]"), " ")
        for (mark in ",.!?;:'") text = text.replace(" $mark", mark.toString())
        while ("\"\"" in text) text = text.replace("\"\"", "\"")
        text = text.replace('r', '\u0281').replace('g', '\u0261')
            .replace("t\u0361\u0283", "\u02a7").replace("t\u0283", "\u02a7")
            .replace("d\u0361\u0292", "\u02a4").replace("d\u0292", "\u02a4")
            .replace("d\u0361z", "\u02a3").replace("dz", "\u02a3")
            .replace("t\u0361s", "ts")
            .replace(spaces, " ").trim()
        return if (terminal.containsMatchIn(text)) text else "$text."
    }

    fun encode(ipa: String): LongArray = "<he>${normalize(ipa)}</he>".map { id(it).toLong() }.toLongArray()

    private fun id(char: Char): Int {
        more[char]?.let { return it }
        val at = SYMBOLS.indexOf(char)
        return if (at >= 0) at else 0
    }
}
