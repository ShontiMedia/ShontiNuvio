package com.nuvio.tv.shonti

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * ShontiNuvio: per-profile content filter, the idea and word lists from Nuvio KE 1.4.0 content filter packs
 * (Arshad-Kamal/Nuvio-KE, GPL-3.0, assets/content_filter_packs.json), with Hebrew words added.
 *
 * Every profile can have filter packs (horror, violence, drugs…) and its own blocked words. A title whose name,
 * description or genres hit an enabled pack or word is removed from every add-on catalog row (Home, Search,
 * folders, See all), so it does not show in that profile. Titles can also be hidden by hand from chosen profiles
 * (long-press poster on the main profile). Only the main profile changes these settings.
 *
 * Unlike KE we do not look titles up on TMDB for keywords: matching is on the text the add-on sends, which keeps
 * Home as fast as it is now. Our kids add-ons already cap by age rating on the server; this is on top of that.
 */
object ShontiContentFilter {
    private const val PREFS = "shonti_content_filter"

    class Pack(
        val id: String,
        val he: String,
        val en: String,
        /** Whole words or phrases, matched in name, description and genres. */
        val words: List<String>,
        /** Genre names, matched against a title's genres only. */
        val genres: List<String> = emptyList(),
    )

    val packs: List<Pack> = listOf(
        Pack(
            "sexual_content", "תוכן מיני", "Sexual content",
            listOf("porn", "porno", "pornography", "erotic", "erotica", "nudity", "nude", "stripper", "brothel",
                "prostitute", "prostitution", "bdsm", "sex", "סקס", "פורנו", "ארוטי", "ארוטית", "ארוטיקה", "עירום",
                "חשפנית", "חשפניות", "זנות", "זונה", "בית בושת"),
        ),
        Pack(
            "lgbtq", "להט\"ב", "LGBTQ",
            listOf("lgbt", "lgbtq", "gay", "lesbian", "bisexual", "transgender", "queer", "drag queen", "homosexual",
                "homosexuality", "same sex", "להטב", "הומו", "הומואים", "הומוסקסואל", "לסבית", "לסביות", "ביסקסואל",
                "טרנסג'נדר", "קוויר", "דראג קווין"),
        ),
        Pack(
            "religion", "דת", "Religion",
            listOf("god", "jesus", "christ", "bible", "biblical", "church", "christianity", "christian faith", "islam",
                "muslim", "quran", "mosque", "hindu", "hinduism", "buddhist", "buddhism", "torah", "synagogue", "jewish",
                "judaism", "prophet", "priest", "nun", "prayer", "spiritual", "spirituality", "religion", "religious",
                "atheism", "atheist", "catholic", "pastor", "rabbi", "imam", "moses", "messiah", "sikh",
                "אלוהים", "ישו", "תנ\"ך", "כנסייה", "נצרות", "אסלאם", "מוסלמי", "קוראן", "מסגד", "תורה", "בית כנסת",
                "יהדות", "נביא", "כומר", "נזירה", "תפילה", "דת", "דתי", "דתית", "אימאם", "משיח"),
        ),
        Pack(
            "occult", "כישוף ושדים", "Occult",
            listOf("witch", "witches", "witchcraft", "occult", "satan", "satanic", "demon", "demons", "demonic",
                "exorcism", "exorcist", "possessed", "seance", "ouija", "black magic", "מכשפה", "מכשפות", "כישוף",
                "שטן", "שטני", "שטנית", "שד", "שדים", "גירוש שדים", "דיבוק", "מגיה שחורה"),
        ),
        Pack(
            "horror", "אימה", "Horror",
            listOf("slasher", "zombie", "zombies", "haunted", "poltergeist", "vampire", "vampires", "werewolf",
                "זומבי", "זומבים", "רדוף", "רדופה", "ערפד", "ערפדים", "איש זאב"),
            genres = listOf("Horror", "אימה"),
        ),
        Pack(
            "violence", "אלימות קשה", "Graphic violence",
            listOf("gore", "gory", "torture", "massacre", "serial killer", "slasher", "dismemberment",
                "graphic violence", "splatter", "עינויים", "עינוי", "טבח", "רוצח סדרתי", "רוצחת סדרתית", "ביתור"),
        ),
        Pack(
            "drugs", "סמים ואלכוהול", "Drugs and alcohol",
            listOf("drug", "drugs", "cocaine", "heroin", "meth", "methamphetamine", "cartel", "addiction", "addict",
                "drunk", "alcoholic", "alcoholism", "drug dealer", "drug use", "overdose", "סמים", "קוקאין",
                "הרואין", "קרטל", "התמכרות", "שיכור", "אלכוהוליסט", "סוחר סמים", "מנת יתר"),
        ),
        Pack(
            "suicide", "התאבדות ופגיעה עצמית", "Suicide and self-harm",
            listOf("suicide", "suicidal", "self harm", "overdose", "התאבדות", "אובדני", "אובדנית", "פגיעה עצמית",
                "מנת יתר"),
        ),
        Pack(
            "abuse", "פגיעה והתעללות", "Abuse",
            listOf("rape", "sexual assault", "sexual abuse", "sexual violence", "trafficking", "molestation", "incest",
                "pedophile", "child abuse", "abuse", "אונס", "תקיפה מינית", "התעללות מינית", "אלימות מינית",
                "סחר בנשים", "סחר בבני אדם", "גילוי עריות", "פדופיל", "התעללות"),
        ),
        Pack(
            "politics", "פוליטיקה וחדשות", "Politics and news",
            listOf("election", "president", "presidential", "congress", "parliament", "politics", "political",
                "politician", "senator", "white house", "בחירות", "נשיא", "קונגרס", "פרלמנט", "כנסת", "פוליטיקה",
                "פוליטי", "פוליטית", "פוליטיקאי", "סנאטור", "הבית הלבן"),
            genres = listOf("News", "Politics", "War & Politics", "חדשות", "פוליטיקה", "מלחמה ופוליטיקה"),
        ),
        Pack(
            "war", "מלחמה", "War",
            listOf("soldier", "soldiers", "army", "military", "world war", "war", "חייל", "חיילים", "צבא", "צבאי",
                "מלחמה", "מלחמת העולם"),
            genres = listOf("War", "War & Politics", "מלחמה", "מלחמה ופוליטיקה"),
        ),
        Pack(
            "crime", "פשע", "Crime",
            listOf("true crime", "murder", "heist", "gangster", "mafia", "רצח", "שוד", "גנגסטר", "מאפיה"),
            genres = listOf("Crime", "פשע"),
        ),
        Pack(
            "romance", "רומנטיקה", "Romance",
            listOf("dating show", "love island", "romance", "רומנטיקה", "תוכנית היכרויות"),
            genres = listOf("Romance", "רומנטיקה", "רומנטי"),
        ),
        Pack(
            "reality_tv", "ריאליטי ואירוח", "Reality and talk shows",
            listOf("reality tv", "talk show", "ריאליטי", "תוכנית אירוח"),
            genres = listOf("Reality", "Reality-TV", "Talk", "Talk-Show", "Soap", "ריאליטי", "אירוח", "טלנובלה",
                "אופרת סבון"),
        ),
        Pack(
            "anime", "אנימה", "Anime",
            listOf("anime", "אנימה"),
            genres = listOf("Anime", "אנימה"),
        ),
        Pack(
            "adult_animation", "אנימציה למבוגרים", "Adult animation",
            listOf("adult animation", "adult animated", "adult cartoon", "adult cartoons", "אנימציה למבוגרים"),
        ),
        Pack(
            "sports_awards", "היאבקות וטקסים", "Wrestling and award shows",
            listOf("sports entertainment", "wrestling", "awards show", "award ceremony", "wwe", "היאבקות",
                "טקס פרסים", "טקס האוסקר"),
        ),
        Pack(
            "gambling", "הימורים", "Gambling",
            listOf("casino", "poker", "gambling", "betting", "gambler", "קזינו", "פוקר", "הימורים", "מהמר"),
        ),
        Pack(
            "scary_kids", "מפחיד לילדים קטנים", "Scary for little kids",
            listOf("ghost", "ghosts", "nightmare", "witch", "scary", "monster", "רוח רפאים", "רוחות רפאים", "סיוט",
                "מכשפה", "מפחיד", "מפחידה", "מפלצת", "מפלצות"),
            genres = listOf("Horror", "אימה"),
        ),
    )

    /** Bumped on every change, so open screens and the compiled-filter cache pick it up. */
    val version = MutableStateFlow(0)

    @Volatile
    var activeProfileId: Int = 1

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    // ---- Settings (per profile) ------------------------------------------------------------------------------

    fun enabledPacks(profileId: Int): Set<String> = prefs?.getStringSet("packs_p$profileId", null)?.toSet().orEmpty()

    fun setPack(profileId: Int, packId: String, enabled: Boolean) {
        val next = enabledPacks(profileId).toMutableSet().apply { if (enabled) add(packId) else remove(packId) }
        prefs?.edit()?.putStringSet("packs_p$profileId", next)?.apply()
        changed()
    }

    fun blockedWords(profileId: Int): List<String> =
        prefs?.getString("words_p$profileId", null).orEmpty()
            .split(',', '\n', '،').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun setBlockedWords(profileId: Int, raw: String) {
        prefs?.edit()?.putString("words_p$profileId", raw.split(',', '\n', '،').map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(", "))?.apply()
        changed()
    }

    /** Titles hidden by hand from [profileId]: id to name (the name is only for the list in settings). */
    fun hiddenTitles(profileId: Int): Map<String, String> =
        prefs?.getStringSet("hidden_p$profileId", null).orEmpty().associate { entry ->
            val cut = entry.indexOf(SEP)
            if (cut < 0) entry to entry else entry.substring(0, cut) to entry.substring(cut + 1)
        }

    fun setHidden(profileId: Int, id: String, name: String, hidden: Boolean) {
        val current = prefs?.getStringSet("hidden_p$profileId", null).orEmpty().filterNot { it == id || it.startsWith(id + SEP) }.toMutableSet()
        if (hidden) current += id + SEP + name
        prefs?.edit()?.putStringSet("hidden_p$profileId", current)?.apply()
        changed()
    }

    fun summary(profileId: Int): Int = enabledPacks(profileId).size + blockedWords(profileId).size + hiddenTitles(profileId).size

    private fun changed() {
        synchronized(this) { compiled.clear() }
        version.value = version.value + 1
    }

    // ---- Filtering --------------------------------------------------------------------------------------------

    private const val SEP = '\u0001'

    private class Compiled(val phrases: List<List<String>>, val genres: Set<String>, val hiddenIds: Set<String>) {
        val isEmpty get() = phrases.isEmpty() && genres.isEmpty() && hiddenIds.isEmpty()
    }

    private val compiled = HashMap<Int, Compiled>()

    private fun compiledFor(profileId: Int): Compiled = synchronized(this) {
        compiled.getOrPut(profileId) {
            val enabled = enabledPacks(profileId)
            val chosen = packs.filter { it.id in enabled }
            val phrases = (chosen.flatMap { it.words } + blockedWords(profileId))
                .map { tokens(it) }.filter { it.isNotEmpty() }.distinct()
            val genres = chosen.flatMap { it.genres }.map { tokens(it).joinToString(" ") }.toSet()
            Compiled(phrases, genres, hiddenTitles(profileId).keys)
        }
    }

    /** [row] without the titles the active profile's filter hides. */
    fun apply(row: CatalogRow): CatalogRow {
        if (prefs == null) return row
        val filter = compiledFor(activeProfileId)
        if (filter.isEmpty) return row
        val kept = row.items.filterNot { blocked(filter, it) }
        return if (kept.size == row.items.size) row else row.copy(items = kept)
    }

    fun isHidden(item: MetaPreview): Boolean {
        if (prefs == null) return false
        val filter = compiledFor(activeProfileId)
        return !filter.isEmpty && blocked(filter, item)
    }

    private fun blocked(filter: Compiled, item: MetaPreview): Boolean {
        if (item.id in filter.hiddenIds) return true
        if (filter.genres.isNotEmpty() && item.genres.any { tokens(it).joinToString(" ") in filter.genres }) return true
        if (filter.phrases.isEmpty()) return false
        val text = tokens(listOfNotNull(item.name, item.description).joinToString(" ") + " " + item.genres.joinToString(" "))
        return filter.phrases.any { phrase -> containsPhrase(text, phrase) }
    }

    private val MARKS = Regex("\\p{M}+")
    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")
    private val HEBREW_PREFIXES = "והבכלמש"

    /** Lower case, no accents or niqqud, gershayim dropped (צה"ל = צהל), split into words. */
    internal fun tokens(text: String): List<String> =
        MARKS.replace(Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
            .replace("\"", "").replace("'", "").replace("״", "").replace("׳", "")
            .split(SPLIT).filter { it.isNotEmpty() }

    private fun containsPhrase(text: List<String>, phrase: List<String>): Boolean {
        if (phrase.size > text.size) return false
        for (start in 0..text.size - phrase.size) {
            if (phrase.indices.all { i -> wordMatches(text[start + i], phrase[i]) }) return true
        }
        return false
    }

    /** Whole-word match; a Hebrew word also matches with up to two prefix letters (ו, ה, ב, כ, ל, מ, ש) in front. */
    private fun wordMatches(word: String, target: String): Boolean {
        if (word == target) return true
        if (word.length <= target.length || !word.endsWith(target)) return false
        val prefix = word.substring(0, word.length - target.length)
        return prefix.length <= 2 && prefix.all { it in HEBREW_PREFIXES } && target.first() in '\u05D0'..'\u05EA'
    }
}
