package com.nuvio.app.shonti.dub

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.exp
import kotlin.math.ln

/**
 * Hebrew letters to sounds (IPA) with the RenikudPlus model (Apache-2.0 weights, MIT code by Maxim Melichov,
 * Yakov Kolani and Morris Alper). This is a port of the package's exact decode: the best joint choice of
 * consonant, vowel and one stress per word. The network itself runs outside; this class only knows its labels.
 *
 * [metadata] reads a named metadata text from the model file.
 */
internal class ShontiDubG2p(private val metadata: (String) -> String?) {
    class Input(val ids: LongArray, val text: String)

    private fun json(key: String): JsonElement =
        Json.parseToJsonElement(requireNotNull(metadata(key)) { "Pronunciation model has no $key" })

    private fun labels(key: String): Map<Int, String> =
        json(key).jsonObject.entries.associate { (id, label) -> id.toInt() to label.jsonPrimitive.contentOrNull.orEmpty() }

    private fun matrix(key: String): Array<FloatArray> =
        json(key).jsonArray.map { row -> row.jsonArray.map { it.jsonPrimitive.float }.toFloatArray() }.toTypedArray()

    private val vocab = json("vocab").jsonObject.entries.associate { (token, id) -> token to id.jsonPrimitive.int }
    private val consonants = labels("consonant_vocab")
    private val vowels = labels("vowel_vocab")
    private val allowed = json("letter_consonant_constraints").jsonObject.entries
        .associate { (letter, ids) -> letter[0] to ids.jsonArray.map { it.jsonPrimitive.int }.toSet() }
    private val geresh = json("geresh_map").jsonObject.entries
        .associate { (letter, label) -> letter[0] to label.jsonPrimitive.contentOrNull.orEmpty() }
    private val vowelByConsonant = matrix("vowel_cond_consonant")
    private val stressByConsonant = matrix("stress_cond_consonant")
    private val stressByVowel = matrix("stress_cond_vowel")
    private val start = json("cls_token_id").jsonPrimitive.int.toLong()
    private val end = json("sep_token_id").jsonPrimitive.int.toLong()
    private val unknown = vocab["[UNK]"] ?: 0

    fun encode(text: String): Input {
        val clean = text.take(MAX_CHARS)
        val ids = LongArray(clean.length + 2)
        ids[0] = start
        clean.forEachIndexed { i, char -> ids[i + 1] = (vocab[char.toString()] ?: unknown).toLong() }
        ids[ids.lastIndex] = end
        return Input(ids, clean)
    }

    /** Each array is the model's output flattened, one row per token of [input]. */
    fun decode(input: Input, consonantLogits: FloatArray, vowelLogits: FloatArray, stressLogits: FloatArray): String {
        val text = input.text
        val c = vowelByConsonant.size
        val v = stressByVowel.size
        val plain = IntArray(text.length)
        val stressed = IntArray(text.length)
        val gain = FloatArray(text.length) { Float.NEGATIVE_INFINITY }
        for (i in text.indices) {
            if (!text[i].isHebrewLetter()) continue
            val row = i + 1
            val rawC = consonantLogits.copyOfRange(row * c, row * c + c)
            val rawV = vowelLogits.copyOfRange(row * v, row * v + v)
            val pc = softmax(rawC)
            val pv = softmax(rawV)
            // The graph adds its own conditioning; take it out so any consonant and vowel can be scored.
            val baseV = FloatArray(v) { k -> rawV[k] - sum(c) { pc[it] * vowelByConsonant[it][k] } }
            val baseS = FloatArray(2) { k ->
                stressLogits[row * 2 + k] - sum(c) { pc[it] * stressByConsonant[it][k] } -
                    sum(v) { pv[it] * stressByVowel[it][k] }
            }
            val logC = logSoftmax(rawC)
            var bestPlain = Float.NEGATIVE_INFINITY
            var bestStressed = Float.NEGATIVE_INFINITY
            for (ci in 0 until c) {
                if (allowed[text[i]]?.contains(ci) == false) continue
                val logV = logSoftmax(FloatArray(v) { baseV[it] + vowelByConsonant[ci][it] })
                for (vi in 0 until v) {
                    val logS = logSoftmax(FloatArray(2) { baseS[it] + stressByConsonant[ci][it] + stressByVowel[vi][it] })
                    val energy = logC[ci] + logV[vi]
                    if (energy + logS[0] > bestPlain) {
                        bestPlain = energy + logS[0]
                        plain[i] = ci * v + vi
                    }
                    // Stress always sits on a vowel.
                    if (vi != 0 && energy + logS[1] > bestStressed) {
                        bestStressed = energy + logS[1]
                        stressed[i] = ci * v + vi
                    }
                }
            }
            gain[i] = bestStressed - bestPlain
        }

        val stressAt = HashSet<Int>()
        var i = 0
        while (i < text.length) {
            if (text[i].isWhitespace()) { i++; continue }
            var best = -1
            while (i < text.length && !text[i].isWhitespace()) {
                if (text[i].isHebrewLetter() && (best < 0 || gain[i] > gain[best])) best = i
                i++
            }
            if (best >= 0) stressAt += best
        }

        return buildString {
            text.forEachIndexed { at, char ->
                if (!char.isHebrewLetter()) {
                    if (char != '\'' && char != '"') append(char)
                    return@forEachIndexed
                }
                val stress = at in stressAt
                val label = if (stress) stressed[at] else plain[at]
                var consonant = consonants[label / v] ?: NONE
                val vowel = vowels[label % v] ?: NONE
                if (text.getOrNull(at + 1) == '\'') geresh[char]?.let { consonant = it }
                val wordFinal = text.getOrNull(at + 1)?.isLetter() != true
                if (char == '\u05d7' && wordFinal && vowel == "a") {
                    if (stress) append(STRESS)
                    append("a\u03c7")
                } else {
                    if (consonant != NONE) append(consonant)
                    if (stress && vowel != NONE) append(STRESS)
                    if (vowel != NONE) append(vowel)
                }
            }
        }
    }

    private fun Char.isHebrewLetter() = this in '\u05d0'..'\u05ea'

    private inline fun sum(count: Int, term: (Int) -> Float): Float {
        var total = 0f
        for (k in 0 until count) total += term(k)
        return total
    }

    private fun softmax(x: FloatArray): FloatArray {
        val max = x.max()
        val e = FloatArray(x.size) { exp(x[it] - max) }
        val total = e.sum()
        return FloatArray(x.size) { e[it] / total }
    }

    private fun logSoftmax(x: FloatArray): FloatArray {
        val max = x.max()
        val total = ln(x.fold(0f) { sum, value -> sum + exp(value - max) })
        return FloatArray(x.size) { x[it] - max - total }
    }

    private companion object {
        const val NONE = "\u2205"
        const val STRESS = '\u02c8'
        const val MAX_CHARS = 400
    }
}
