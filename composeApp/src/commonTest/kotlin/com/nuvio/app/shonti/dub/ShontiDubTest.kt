package com.nuvio.app.shonti.dub

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShontiDubTest {
    private fun texts(vararg cues: Triple<Long, Long, String>) = ShontiDubText.lines(cues.toList()).map { it.text }

    @Test
    fun readsOnlyWhatIsSpoken() {
        assertEquals(
            listOf("אני בא."),
            texts(
                Triple(0L, 1_000L, "♪ שיר ♪"),
                Triple(1_000L, 2_000L, "<i>[דלת נטרקת]</i>"),
                Triple(2_000L, 3_000L, "<i>אני\nבא.</i>"),
            ),
        )
    }

    @Test
    fun twoDashesAreTwoPeople() {
        val lines = ShontiDubText.lines(listOf(Triple(1_000L, 3_000L, "- מי שם?\n- אני.")))
        assertEquals(2, lines.size)
        assertEquals(1_000L, lines[0].startMs)
        assertEquals(lines[0].endMs, lines[1].startMs)
        assertEquals(3_000L, lines[1].endMs)
    }

    @Test
    fun aDashAfterTheFirstSentenceIsTheAnswer() {
        assertEquals(listOf("מה שמך?", "פיטר ג'ושוע."), texts(Triple(0L, 2_000L, "מה שמך? -פיטר ג'ושוע.")))
        assertEquals(listOf("מה שמך?", "פיטר."), texts(Triple(0L, 2_000L, "מה שמך?\n- פיטר.")))
        assertEquals(listOf("הוא בא - ואז הלך."), texts(Triple(0L, 2_000L, "הוא בא - ואז הלך.")))
    }

    @Test
    fun otherLanguagesAreNotHebrew() {
        assertFalse(ShontiDubText.isHebrew(listOf(Triple(0L, 1L, "Hello"), Triple(1L, 2L, "Bye"))))
        assertTrue(ShontiDubText.isHebrew(listOf(Triple(0L, 1L, "שלום"), Triple(1L, 2L, "ביי"))))
    }

    @Test
    fun shortFormsAreReadInFull() {
        val read = mapOf(
            "גב' כהן, שבי." to "גברת כהן, שבי.",
            "תגידי לגב׳ לוי" to "תגידי לגברת לוי",
            "הד\"ר גר בארה״ב." to "הדוקטור גר בארצות הברית.",
            "נסענו 5 ק\"מ ב-3%" to "נסענו חמישה קילומטר בשלושה אחוז",
            "ביום ג' בכיתה ב'" to "ביום שלישי בכיתה בט",
            "ברוך ה', המנכ\"ל הגיע" to "ברוך השם, המנכ\"ל הגיע",
            "ג'... ג'ון, 'הגב' שלי כואב" to "ג'... ג'ון, 'הגב' שלי כואב",
            "הפיצ' בקולג' וינטג'" to "הפיצ' בקולג' וינטג'",
        )
        for ((written, spoken) in read) assertEquals(listOf(spoken), texts(Triple(0L, 1_000L, written)))
    }

    @Test
    fun aYearJoinsItsPrefix() {
        val line = texts(Triple(0L, 2_000L, "זה קרה ב-1987.")).single()
        assertTrue("באלף" in line, line)
        assertFalse(line.any { it.isDigit() }, line)
    }

    @Test
    fun pitchTellsManFromWoman() {
        assertEquals(ShontiDubGender.MAN, heard(110.0))
        assertEquals(ShontiDubGender.WOMAN, heard(215.0))
    }

    private fun heard(hz: Double): ShontiDubGender {
        val rate = 48_000
        val sound = FloatArray(rate * 2) { i -> (1..5).sumOf { sin(2 * PI * hz * it * i / rate) / it }.toFloat() * 0.2f }
        val pitch = ShontiDubPitch()
        for (from in sound.indices step 4_800) {
            pitch.accept(sound.copyOfRange(from, from + 4_800), 4_800, rate, from * 1_000_000L / rate)
        }
        assertTrue(pitch.covers(200, 1_700))
        assertFalse(pitch.covers(5_000, 6_000))
        return pitch.gender(200, 1_700)
    }

    @Test
    fun anAnswerTooShortToHearIsTheOtherPerson() {
        val lines = ShontiDubText.lines(
            listOf(Triple(0L, 2_000L, "שלום לך."), Triple(2_000L, 4_000L, "מה שמך?\n- פיטר."), Triple(4_000L, 5_000L, "יופי.")),
        )
        assertEquals(listOf(false, false, true, false), lines.map { it.answers })
        val (man, woman, unknown) = listOf(ShontiDubGender.MAN, ShontiDubGender.WOMAN, ShontiDubGender.UNKNOWN)
        assertEquals(man, ShontiDubPitch.speaker(lines, listOf(man, woman, unknown, unknown), 2, woman))
        assertEquals(woman, ShontiDubPitch.speaker(lines, listOf(woman, woman, unknown, unknown), 2, woman))
        assertEquals(man, ShontiDubPitch.speaker(lines, listOf(man, woman, unknown, unknown), 3, man))
    }

    @Test
    fun theWordsCanTellWhoSpeaks() {
        for (line in listOf("אני שמחה שגם אתה רואה", "אני לא אוהבת אותו.", "תבין, אני חוזרת היום לפריז.", "כשאני מדברת לאט.", "אני צריכה ללכת")) {
            assertEquals(ShontiDubGender.WOMAN, ShontiDubText.saidBy(line), line)
        }
        for (line in listOf("אני חושב שעשינו את זה", "אני ממש מתנצל.", "גם אני חוזר לפריז.", "אני לא כועס.", "אני מסתדר עם כולם", "אני בטוח")) {
            assertEquals(ShontiDubGender.MAN, ShontiDubText.saidBy(line), line)
        }
        for (line in listOf("אני רוצה ללכת", "אוכל לדבר בכנות?", "אני אוכל לבוא", "אני כאן.", "אני אשלח לך", "אני מחר בבית", "שמי רג'ינה", "אני עם אשתי", "אתה יודע מה")) {
            assertEquals(ShontiDubGender.UNKNOWN, ShontiDubText.saidBy(line), line)
        }
    }

    @Test
    fun aLateSubtitleIsNoticed() {
        val lines = (0 until 24).map { ShontiDubLine(it, 2_000L + it * 4_000 + it % 5 * 300, 3_200L + it * 4_000 + it % 7 * 250, "שלום") }
        for (early in listOf(0L, 300L)) {
            val pitch = ShontiDubPitch()
            val chunk = FloatArray(800)
            for (part in 0 until 1_050) {
                val at = part * 100L
                val speaks = lines.any { at + early >= it.startMs && at + early < it.endMs }
                for (i in chunk.indices) {
                    chunk[i] = if (speaks) (0.2 * kotlin.math.sin(2 * kotlin.math.PI * 200 * (part * 800 + i) / 8_000)).toFloat() else 0f
                }
                pitch.accept(chunk, chunk.size, 8_000, at * 1_000)
            }
            assertEquals(-early, pitch.shift(lines))
            assertEquals(0L, pitch.shift(lines.take(10)))
        }
    }

    @Test
    fun linesOfTheSamePersonDecideTogether() {
        val rate = 48_000
        val pitch = ShontiDubPitch()
        // Three clear lines of a woman, then one where her voice drops to a man's height.
        val sound = FloatArray(rate * 8) { i ->
            val hz = if (i < rate * 6) 215.0 else 148.0
            (1..5).sumOf { sin(2 * PI * hz * it * i / rate) / it }.toFloat() * 0.2f
        }
        for (from in sound.indices step 4_800) {
            pitch.accept(sound.copyOfRange(from, from + 4_800), 4_800, rate, from * 1_000_000L / rate)
        }
        val lines = List(4) { ShontiDubLine(it, it * 2_000L + 100, it * 2_000L + 1_800, "כן") }
        val alone = ShontiDubEar(pitch, null)
        val together = ShontiDubEar(pitch, print = { _, _ -> floatArrayOf(3f, 4f) })
        lines.forEach { assertTrue(alone.listen(it)) }
        lines.forEach { assertTrue(together.listen(it)) }
        assertFalse(together.listen(lines[0]))
        assertEquals(ShontiDubGender.MAN, alone.gender(lines[3]))
        assertEquals(ShontiDubGender.WOMAN, together.gender(lines[3]))
    }

    @Test
    fun theOtherVoiceNearbyIsTheListener() {
        val lines = List(2) { ShontiDubLine(it, it * 2_000L, it * 2_000L + 1_500, "כן") }
        val genders = listOf(ShontiDubGender.MAN, ShontiDubGender.WOMAN)
        assertEquals(ShontiDubGender.WOMAN, ShontiDubPitch.listener(lines, genders, 0))
        assertEquals(ShontiDubGender.UNKNOWN, ShontiDubPitch.listener(lines, List(2) { ShontiDubGender.MAN }, 0))
    }

    @Test
    fun aManWithAHighVoiceIsAMan() {
        val rate = 48_000
        val pitch = ShontiDubPitch()
        val sound = FloatArray(rate * 2) { i -> (1..5).sumOf { sin(2 * PI * 215.0 * it * i / rate) / it }.toFloat() * 0.2f }
        for (from in sound.indices step 4_800) {
            pitch.accept(sound.copyOfRange(from, from + 4_800), 4_800, rate, from * 1_000_000L / rate)
        }
        val line = ShontiDubLine(0, 100, 1_800, "כן")
        val byPitch = ShontiDubEar(pitch, null)
        val byVoice = ShontiDubEar(pitch, null) { _, _ -> -4f }
        assertTrue(byPitch.listen(line) && byVoice.listen(line))
        assertEquals(ShontiDubGender.WOMAN, byPitch.gender(line))
        assertEquals(ShontiDubGender.MAN, byVoice.gender(line))
    }

    @Test
    fun everyCharacterKeepsOneVoice() {
        val woman = ShontiDubGender.WOMAN
        fun line(at: Int, print: FloatArray) = ShontiDubCast.Heard(at * 2_000L, woman, 1_500, print)
        val anna = floatArrayOf(1f, 0f, 0f)
        val dana = floatArrayOf(0f, 1f, 0f)
        val cast = ShontiDubCast()
        val first = List(6) { line(it, anna) }
        cast.update(first)
        val chosen = ShontiDubVoice.TAMAR
        // The first character has the chosen voice, and so has somebody not known yet.
        assertEquals(chosen, cast.voice(0, woman, anna, chosen))
        assertEquals(chosen, cast.voice(99_000, woman, dana, chosen))
        val second = List(8) { line(it + 6, dana) }
        cast.update(first + second)
        val hers = cast.voice(second[0].at, woman, dana, chosen)
        assertTrue(hers != chosen && hers.gender == woman)
        // Later in the film, with only one of them heard, both are still who they were.
        cast.update(List(4) { line(it + 500, dana) })
        assertEquals(hers, cast.voice(1_000_000, woman, dana, chosen))
        assertEquals(chosen, cast.voice(5_000_000, woman, anna, chosen))
        // A man never gets a woman's voice.
        assertEquals(ShontiDubVoice.DAVID, cast.voice(0, ShontiDubGender.MAN, anna, ShontiDubVoice.DAVID))
    }
}
