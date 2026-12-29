package com.nuvio.app.shonti.dub

import kotlin.math.sqrt

/**
 * Tells the film's characters apart by their voice prints and gives each his own dub voice, the same one through
 * the film. A person needs [ENOUGH] lines to become a character; until then the viewer's chosen voice speaks.
 */
internal class ShontiDubCast {
    /** One heard line: when it starts, whose kind of voice, how long, and its voice print (length 1). */
    class Heard(val at: Long, val gender: ShontiDubGender, val lengthMs: Long, val print: FloatArray)

    /** [place] counts the characters of one gender in the order they were met; the first has the chosen voice. */
    private class Person(val gender: ShontiDubGender, val place: Int, var centre: FloatArray)

    private val people = ArrayList<Person>()

    /** Whose each line ever was, to know the same person again; [now] holds only what the last look found. */
    private val owners = HashMap<Long, Person>()
    private val now = HashMap<Long, Person>()

    /** Goes over everything heard lately and settles who is who. */
    fun update(heard: List<Heard>) {
        now.clear()
        for (gender in listOf(ShontiDubGender.WOMAN, ShontiDubGender.MAN)) {
            val lines = heard.filter { it.gender == gender && it.lengthMs >= LONG_MS }.takeLast(MOST)
            val taken = HashSet<Person>()
            for (group in groups(lines).filter { it.size >= ENOUGH }.sortedByDescending { it.size }) {
                val centre = centre(group.map { it.print })
                // The person most of these lines belonged to before, or one met earlier who sounds like this.
                val known = group.mapNotNull { owners[it.at] }.filter { it.gender == gender && it !in taken }
                    .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                    ?: people.filter { it.gender == gender && it !in taken && it.centre.likeness(centre) > SAME }
                        .maxByOrNull { it.centre.likeness(centre) }
                val person = known ?: Person(gender, people.count { it.gender == gender }, centre).also { people += it }
                person.centre = centre
                taken += person
                for (line in group) now[line.at] = person
            }
        }
        owners += now
    }

    /** The voice for a line said by a [gender]; [print] is null when the line was too short to tell. */
    fun voice(at: Long, gender: ShontiDubGender, print: FloatArray?, chosen: ShontiDubVoice): ShontiDubVoice {
        val person = now[at]?.takeIf { it.gender == gender } ?: print?.let { mine ->
            // Whoever is in this part of the film first; someone from earlier only when he clearly sounds like it.
            now.values.toSet().closest(gender, mine, NEAR) ?: people.closest(gender, mine, SAME)
        }
        val place = person?.place ?: 0
        if (place == 0) return chosen
        val others = (if (gender == ShontiDubGender.WOMAN) WOMEN else MEN) - chosen
        return others[(place - 1) % others.size]
    }

    private fun Collection<Person>.closest(gender: ShontiDubGender, print: FloatArray, least: Float): Person? =
        filter { it.gender == gender }.maxByOrNull { it.centre.likeness(print) }?.takeIf { it.centre.likeness(print) > least }

    /** Joins the two groups that sound most alike, on average over their lines, until none are alike enough. */
    private fun groups(lines: List<Heard>): List<List<Heard>> {
        val groups = lines.map { mutableListOf(it) }.toMutableList<MutableList<Heard>?>()
        val alike = Array(lines.size) { a -> FloatArray(lines.size) { b -> if (a == b) -1f else lines[a].print.likeness(lines[b].print) } }
        while (true) {
            var best = ALIKE
            var first = -1
            var second = -1
            for (a in groups.indices) {
                if (groups[a] == null) continue
                for (b in 0 until a) {
                    if (groups[b] != null && alike[a][b] > best) {
                        best = alike[a][b]
                        first = b
                        second = a
                    }
                }
            }
            if (first < 0) return groups.filterNotNull()
            val into = groups[first]!!
            val from = groups[second]!!
            for (other in groups.indices) {
                if (groups[other] == null || other == first || other == second) continue
                val joined = (alike[first][other] * into.size + alike[second][other] * from.size) / (into.size + from.size)
                alike[first][other] = joined
                alike[other][first] = joined
            }
            into += from
            groups[second] = null
        }
    }

    private fun centre(prints: List<FloatArray>): FloatArray {
        val sum = FloatArray(prints[0].size)
        for (print in prints) for (i in sum.indices) sum[i] += print[i]
        val length = sqrt(sum.fold(0f) { total, value -> total + value * value }).coerceAtLeast(1e-6f)
        for (i in sum.indices) sum[i] /= length
        return sum
    }

    private fun FloatArray.likeness(other: FloatArray): Float {
        var sum = 0f
        for (i in indices) sum += this[i] * other[i]
        return sum
    }

    private companion object {
        const val ENOUGH = 4
        const val LONG_MS = 900L
        const val MOST = 160

        /** Checked on scenes with known speakers: 0.35 to 0.4 keeps people apart without splitting one in two. */
        const val ALIKE = 0.35f
        const val NEAR = 0.1f
        const val SAME = 0.55f

        /** Each next voice is the one least like those before it. Ethan is left out: he sounds like a woman at times. */
        val WOMEN = listOf(
            ShontiDubVoice.YAEL, ShontiDubVoice.SHIRA, ShontiDubVoice.MAYA, ShontiDubVoice.TAMAR,
            ShontiDubVoice.SARA, ShontiDubVoice.EMMA, ShontiDubVoice.LILY, ShontiDubVoice.NOA,
        )
        val MEN = listOf(
            ShontiDubVoice.DAVID, ShontiDubVoice.ARIEL, ShontiDubVoice.MICHAEL, ShontiDubVoice.JONATHAN,
            ShontiDubVoice.ADAM, ShontiDubVoice.DANIEL,
        )
    }
}
