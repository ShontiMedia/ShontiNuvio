package com.nuvio.tv.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/**
 * ShontiNuvio: the Sports page (ported from NuvioTVLauncher) writes its words in English in the code, and some of
 * them also act as keys ("Today", "Tomorrow"). So the words are translated only where they are drawn: every text
 * on the page goes through [sportsText], which swaps a whole known phrase (or a known pattern, such as
 * "Matchday 5") for its Hebrew when the app is in Hebrew. Player names, and team and league names
 * other than the Israeli ones, are left as they are.
 */
@Composable
internal fun sportsText(text: String): String {
    val lang = LocalConfiguration.current.locales[0]?.language
    val hebrew = lang == "iw" || lang == "he"
    return androidx.compose.runtime.remember(text, hebrew) { if (hebrew) SportsHebrew.translate(text) else text }
}

/** A live game's status ("1st · 4:12", "Halftime"), its part of the game named as [sport] calls it. */
@Composable
internal fun sportsStatusText(status: String, sport: com.nuvio.tv.livetv.sports.Sport): String {
    val lang = LocalConfiguration.current.locales[0]?.language
    val hebrew = lang == "iw" || lang == "he"
    return androidx.compose.runtime.remember(status, sport, hebrew) { if (hebrew) SportsHebrew.status(status, sport) else status }
}

/** [text], built from [ev]'s status ("3rd · 6:06"), its part of the game named as the game's sport calls it. */
@Composable
internal fun gameStatusText(ev: com.nuvio.tv.livetv.sports.SportsEvent, text: String): String =
    com.nuvio.tv.livetv.sports.SportsCatalog.league(ev.leagueId)?.sport?.let { sportsStatusText(text, it) } ?: sportsText(text)

internal object SportsHebrew {

    /**
     * Texts already translated: the page redraws the same words over and over (a clock, scores),
     * and working one out takes up to ~30 pattern checks.
     */
    private val done = android.util.LruCache<String, String>(1_500)

    fun translate(text: String): String {
        if (text.isBlank() || text.length > 240) return text
        done.get(text)?.let { return it }
        return work(text).also { done.put(text, it) }
    }

    fun status(text: String, sport: com.nuvio.tv.livetv.sports.Sport): String {
        val word = when (sport) {
            com.nuvio.tv.livetv.sports.Sport.BASKETBALL, com.nuvio.tv.livetv.sports.Sport.AMERICAN_FOOTBALL -> "רבע"
            com.nuvio.tv.livetv.sports.Sport.HOCKEY -> "שליש"
            com.nuvio.tv.livetv.sports.Sport.BASEBALL -> "אינינג"
            else -> "חלק"
        }
        return text.split(" · ").joinToString(" · ") { part(it.trim(), word) ?: whole(it) ?: it }
    }

    /** The part of the game being played ("1st", "Q3", "End of 2nd", "OT"), or null. */
    private fun part(text: String, word: String): String? {
        if (text.equals("OT", true)) return "הארכה"
        val m = PART.matchEntire(text) ?: return null
        val name = "$word ${m.groupValues[2]}"
        return if (m.groupValues[1].isEmpty()) name else "סוף $name"
    }

    private val PART = Regex("(End(?: of)? )?(?:Q(?=\\d+$)|(?=\\d+(?:st|nd|rd|th)$))(\\d+)(?:st|nd|rd|th)?", RegexOption.IGNORE_CASE)
    private val CLOCK = Regex("\\d{1,2}:\\d{2}|\\d{1,2}\\.\\d")

    private fun work(text: String): String {
        val trimmed = text.trim()
        EXACT[trimmed.uppercase()]?.let { return text.replace(trimmed, it) }
        // "1st · 4:12": beside a game clock it's a part of the game, not a place in the table.
        val parts = trimmed.split(" · ")
        if (parts.size == 2 && CLOCK.matches(parts[1])) part(parts[0], "חלק")?.let { return "$it · ${parts[1]}" }
        // Joined parts ("NEXT FOR BAYERN · TODAY", "OK: game info  ·  Hold OK: watch it"): each part on its own.
        if (text.contains(" · ") || text.contains("  ·  ")) {
            return SEPARATOR.split(text).let { parts ->
                val seps = SEPARATOR.findAll(text).map { it.value }.toList()
                buildString {
                    parts.forEachIndexed { i, part ->
                        append(whole(part) ?: part)
                        if (i < seps.size) append(seps[i])
                    }
                }
            }
        }
        return whole(text) ?: text
    }

    private val SEPARATOR = Regex("\\s+·\\s+")

    private fun whole(text: String): String? {
        if (text.isBlank()) return null
        val trimmed = text.trim()
        EXACT[trimmed.uppercase()]?.let { return text.replace(trimmed, it) }
        for ((re, make) in PATTERNS) {
            val m = re.matchEntire(trimmed) ?: continue
            return text.replace(trimmed, make(m))
        }
        // An icon in front ("🔔  Reminder set"): the words after it.
        ICON_PREFIX.matchEntire(trimmed)?.let { m ->
            val rest = m.groupValues[2]
            val done = EXACT[rest.uppercase()] ?: PATTERNS.firstNotNullOfOrNull { (re, make) -> re.matchEntire(rest)?.let(make) }
            if (done != null) return text.replace(trimmed, m.groupValues[1] + done)
        }
        return null
    }

    private val ICON_PREFIX = Regex("([^\\p{L}\\p{N}]+?\\s+)(\\p{L}.*)")

    private fun sub(s: String): String = EXACT[s.trim().uppercase()] ?: s

    private val PATTERNS: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        Regex("in (\\d+) h (\\d+)") to { m -> "בעוד ${m.groupValues[1]} ש' ${m.groupValues[2]} ד'" },
        Regex("in (\\d+) min") to { m -> "בעוד ${m.groupValues[1]} דק'" },
        Regex("in 1 day(?: (\\d+) h)?") to { m -> "בעוד יום" + m.groupValues[1].let { if (it.isEmpty()) "" else " ו-$it ש'" } },
        Regex("in (\\d+) days(?: (\\d+) h)?") to { m -> "בעוד ${m.groupValues[1]} ימים" + m.groupValues[2].let { if (it.isEmpty()) "" else " ו-$it ש'" } },
        Regex("(\\d+)(?:st|nd|rd|th)") to { m -> "מקום ${m.groupValues[1]}" },
        Regex("NEXT FOR (.+)", RegexOption.IGNORE_CASE) to { m -> "המשחק הבא של ${sub(m.groupValues[1])}" },
        Regex("(Today|Tomorrow|Yesterday|Tonight) (\\d.*)", RegexOption.IGNORE_CASE) to { m -> "${sub(m.groupValues[1])} ${m.groupValues[2]}" },
        Regex("(\\d+)(?:st|nd|rd|th) in (.+)") to { m -> "מקום ${m.groupValues[1]} ב-${sub(m.groupValues[2])}" },
        Regex("1 games? ahead") to { _ -> "עוד משחק אחד" },
        Regex("(\\d+) games ahead") to { m -> "עוד ${m.groupValues[1]} משחקים" },
        Regex("1 game") to { _ -> "משחק אחד" },
        Regex("(\\d+) games") to { m -> "${m.groupValues[1]} משחקים" },
        Regex("(.+) table") to { m -> "טבלת ${sub(m.groupValues[1])}" },
        Regex("(.+) standings") to { m -> "דירוג ${sub(m.groupValues[1])}" },
        Regex("FOLLOWING · (\\d+)", RegexOption.IGNORE_CASE) to { m -> "במעקב · ${m.groupValues[1]}" },
        Regex("Follow (.+)") to { m -> "לעקוב אחרי ${sub(m.groupValues[1])}" },
        Regex("Matchday (\\d+)", RegexOption.IGNORE_CASE) to { m -> "מחזור ${m.groupValues[1]}" },
        Regex("Round (\\d.*)", RegexOption.IGNORE_CASE) to { m -> "סיבוב ${m.groupValues[1]}" },
        Regex("Week (\\d+)", RegexOption.IGNORE_CASE) to { m -> "שבוע ${m.groupValues[1]}" },
        Regex("Scores updated (.+)") to { m -> "התוצאות עודכנו ${m.groupValues[1]}" },
        Regex("Started (.+)") to { m -> "התחיל ${m.groupValues[1]}" },
        Regex("Starts (.+)") to { m -> "מתחיל ${m.groupValues[1]}" },
        Regex("Guess: (.+)") to { m -> "ניחוש: " + (whole(m.groupValues[1]) ?: m.groupValues[1]) },
        Regex("Usually on (.+) \\(365Scores\\)") to { m -> "בדרך כלל ב-${m.groupValues[1]} (לפי 365Scores)" },
        Regex("(.+) \\(365Scores\\)") to { m -> "${m.groupValues[1]} (לפי 365Scores)" },
        Regex("On TV: (.+)") to { m -> "בטלוויזיה: ${m.groupValues[1]}" },
        Regex("Now: (.+)") to { m -> "עכשיו: ${m.groupValues[1]}" },
        Regex("Next: (.+)") to { m -> "הבא: ${m.groupValues[1]}" },
        Regex("Live table: (.+)") to { m -> "טבלה חיה: ${m.groupValues[1]}" },
        Regex("Use (.+) for more games\\?") to { m -> "להשתמש ב-${m.groupValues[1]} למשחקים נוספים?" },
        Regex("SWITCHING IN (.+)", RegexOption.IGNORE_CASE) to { m -> "מעבר בעוד ${m.groupValues[1]}" },
        Regex("(.+) · the next 7 days") to { m -> "${m.groupValues[1]} · 7 הימים הקרובים" },
        Regex("Getting the (.+)…") to { m -> "טוען את ${m.groupValues[1]}…" },
        Regex("Add-on stream · (.+)") to { m -> "שידור מתוסף · ${m.groupValues[1]}" },
        Regex("(.+) SCORE!") to { m -> "${sub(m.groupValues[1])} כובשת!" },
        // A game's title: only the Israeli teams have Hebrew names here.
        Regex("(.+) v (.+)") to { m ->
            val (a, b) = m.destructured
            if (sub(a) == a && sub(b) == b) m.value else "${sub(a)} - ${sub(b)}"
        },
        Regex("LIVE (.+)") to { m -> "חי ${m.groupValues[1]}" },
        Regex("‹\\s+(.+)") to { m -> "‹  ${sub(m.groupValues[1])}" },
        Regex("(.+?)\\s+›") to { m -> "${sub(m.groupValues[1])}  ›" },
        Regex("▶ (.+)") to { m -> "▶ ${sub(m.groupValues[1])}" },
        Regex("● (.+)") to { m -> "● ${sub(m.groupValues[1])}" },
    )

    private val EXACT: Map<String, String> = listOf(
        // Sports
        "American Football" to "פוטבול אמריקאי",
        "Basketball" to "כדורסל",
        "Hockey" to "הוקי",
        "Baseball" to "בייסבול",
        "Football" to "כדורגל",
        "Rugby" to "רוגבי",
        "Fighting" to "קרבות",
        "Racing" to "מרוצים",
        "Golf" to "גולף",
        "Tennis" to "טניס",
        "Cricket" to "קריקט",
        "Darts" to "חצים",
        "Snooker" to "סנוקר",
        "Wrestling" to "היאבקות",
        "Aussie Rules" to "פוטבול אוסטרלי",
        "Volleyball" to "כדורעף",
        "Lacrosse" to "לקרוס",
        "Gaelic Games" to "משחקים גאליים",
        "Netball" to "נטבול",
        "Handball" to "כדוריד",
        "More Sports" to "ענפים נוספים",
        "Sports" to "ספורט",
        // The Israeli leagues and their teams (365Scores' English names)
        "Israeli Premier League" to "ליגת העל",
        "Winner League" to "ליגת ווינר",
        "Maccabi Tel Aviv" to "מכבי תל אביב",
        "Hapoel Tel Aviv" to "הפועל תל אביב",
        "Hapoel Beer Sheva" to "הפועל באר שבע",
        "Hapoel Be'er Sheva" to "הפועל באר שבע",
        "Maccabi Netanya" to "מכבי נתניה",
        "Maccabi Haifa" to "מכבי חיפה",
        "Beitar Jerusalem" to "בית\"ר ירושלים",
        "Bnei Sakhnin" to "בני סכנין",
        "Hapoel Haifa" to "הפועל חיפה",
        "Maccabi Petah Tikva" to "מכבי פתח תקווה",
        "Hapoel Ramat Gan" to "הפועל רמת גן",
        "Kiryat Shmona" to "עירוני קריית שמונה",
        "Hapoel Petah Tikva" to "הפועל פתח תקווה",
        "Hapoel Jerusalem" to "הפועל ירושלים",
        "Ironi Tiberias" to "עירוני טבריה",
        "Maccabi Bnei Raina" to "מכבי בני ריינה",
        "FC Ashdod" to "מ.ס. אשדוד",
        "Maccabi Rishon Lezion" to "מכבי ראשון לציון",
        "Hapoel Galil Elion" to "הפועל גליל עליון",
        "Maccabi Ashdod" to "מכבי אשדוד",
        "Ironi Ness Ziona" to "עירוני נס ציונה",
        "Hapoel Holon" to "הפועל חולון",
        "Bnei Hertzliya" to "בני הרצליה",
        "Hapoel Ironi Eilat" to "הפועל אילת",
        "Maccabi Ironi Ramat Gan" to "מכבי רמת גן",
        "Ironi Kiryat Ata" to "עירוני קריית אתא",
        "Hapoel HaEmek" to "הפועל העמק",
        "Hapoel Beer Sheva/Dimona" to "הפועל באר שבע/דימונה",
        // Page and tabs
        "My Sports" to "הספורט שלי",
        "All Events" to "כל האירועים",
        "Tables" to "טבלאות",
        "Table" to "טבלה",
        "Events" to "אירועים",
        "Teams" to "קבוצות",
        "Players" to "שחקנים",
        "Overview" to "סקירה",
        "Streams" to "שידורים",
        "Channels" to "ערוצים",
        "League" to "ליגה",
        "Conference" to "קונפרנס",
        "Division" to "דיוויזיה",
        "Multiview" to "מסך מפוצל",
        "Live & Upcoming" to "חי ובקרוב",
        "Live games" to "משחקים חיים",
        "Other" to "אחר",
        "Live Now" to "משודר עכשיו",
        "LIVE NOW" to "משודר עכשיו",
        "Coming Up" to "בקרוב",
        "Follow Teams & Leagues" to "מעקב אחרי קבוצות וליגות",
        "Choose Leagues" to "בחירת ליגות",
        "Edit League List" to "עריכת רשימת הליגות",
        "Arrange My Sports" to "סידור הספורט שלי",
        "Arrange" to "סידור",
        "See Everything" to "הצג הכול",
        "Search teams and leagues" to "חיפוש קבוצות וליגות",
        "Search leagues" to "חיפוש ליגות",
        "Searching teams…" to "מחפש קבוצות…",
        "Getting the teams…" to "טוען קבוצות…",
        "Getting today's games…" to "טוען את משחקי היום…",
        "Nothing yet: pick a team below." to "עוד אין כלום: בחרו קבוצה למטה.",
        "Follow some teams or leagues first." to "קודם עקבו אחרי כמה קבוצות או ליגות.",
        "Follow teams and leagues to see their games here." to "עקבו אחרי קבוצות וליגות כדי לראות כאן את המשחקים שלהן.",
        "You're not following any teams yet." to "עדיין לא עוקבים אחרי אף קבוצה.",
        "Teams: their games, reminders and scoring alerts. Leagues: their schedule on My Sports." to "קבוצות: המשחקים שלהן, תזכורות והתראות שערים. ליגות: לוח המשחקים שלהן ב\"הספורט שלי\".",
        "Follow it to see them on My Sports. Follow a name (a player, a team) to catch shows that mention it." to "עקבו כדי לראות אותם ב\"הספורט שלי\". עקבו אחרי שם (שחקן, קבוצה) כדי לתפוס תוכניות שמזכירות אותו.",
        "Not on your Hub by default" to "לא מוצג כברירת מחדל",
        "Follow a name" to "מעקב אחרי שם",
        "A player, driver, fighter or team" to "שחקן, נהג, לוחם או קבוצה",
        "Follow" to "מעקב",
        "Following" to "במעקב",
        "FOLLOWING · OK TO UNFOLLOW" to "במעקב · OK להסרה",
        "OK TO FOLLOW" to "OK למעקב",
        "OK on one to stop following it" to "OK על אחד כדי להפסיק לעקוב",
        "Everything you follow, soonest first" to "כל מה שבמעקב, הקרוב ביותר ראשון",
        "Couldn't get this league's teams. Try again in a little while." to "לא הצלחנו לטעון את קבוצות הליגה. נסו שוב בעוד כמה רגעים.",
        "No leagues match that search." to "אין ליגות שמתאימות לחיפוש.",
        "Remove leagues you never want to see. They stay gone until you add them back. Leagues you follow always show. OK turns a league on or off, and opens or closes a sport." to "הסירו ליגות שלא תרצו לראות. הן לא יחזרו עד שתוסיפו אותן שוב. ליגות במעקב תמיד מוצגות. OK מדליק או מכבה ליגה, ופותח או סוגר ענף.",
        "Done" to "סיום",
        "Close" to "סגירה",
        "Save" to "שמירה",
        "Edit" to "עריכה",
        "Remove" to "הסרה",
        "All" to "הכול",
        "Both" to "שניהם",
        "Others" to "אחרים",
        "Home" to "בית",
        "Away" to "חוץ",
        "HOME" to "בית",
        "AWAY" to "חוץ",
        // Days and time
        "Today" to "היום",
        "Tomorrow" to "מחר",
        "Yesterday" to "אתמול",
        "Tonight" to "הערב",
        "This Week" to "השבוע",
        "Later today" to "מאוחר יותר היום",
        "All day" to "כל היום",
        "NOW" to "עכשיו",
        "NEXT" to "הבא",
        "SOON" to "בקרוב",
        // Game states and badges
        "LIVE" to "חי",
        "Live" to "חי",
        "FINAL" to "סיום",
        "Final" to "סיום",
        "FINISHED" to "הסתיים",
        "Ended" to "הסתיים",
        "POSTPONED" to "נדחה",
        "Postponed" to "נדחה",
        "DIDN'T START" to "לא התחיל",
        "Half-time" to "מחצית",
        "PLAYING" to "מתנגן",
        "Playing" to "מתנגן",
        "STARTING…" to "מתחיל…",
        "Starting" to "מתחיל",
        "Starting soon" to "מתחיל בקרוב",
        "Starting now" to "מתחיל עכשיו",
        "Starting in a minute" to "מתחיל בעוד דקה",
        "Showing it now" to "משודר עכשיו",
        "SHOWING IT" to "משודר",
        "Might be showing it" to "אולי משודר",
        "MAYBE" to "אולי",
        "Something else on now" to "משודר עכשיו משהו אחר",
        "BEST MATCH" to "ההתאמה הטובה",
        "BEST" to "הכי טוב",
        "WATCHING ON" to "צופים ב",
        "ON YOUR CHANNELS" to "בערוצים שלך",
        "YOUR CHANNELS" to "הערוצים שלך",
        "THIS GAME" to "המשחק הזה",
        "TEAM" to "קבוצה",
        "SCORE" to "תוצאה",
        "GOAL" to "גול",
        "SUB" to "חילוף",
        "INJ" to "פציעה",
        "TAC" to "טקטיקה",
        "tied" to "שוויון",
        "vs" to "נגד",
        "WIN" to "ניצחון",
        "Win Chance" to "סיכוי לניצחון",
        "LATEST SCORING" to "שערים אחרונים",
        "LEADERS" to "מובילים",
        "ALSO STOOD OUT" to "בלטו גם",
        "PLAYER OF THE GAME" to "שחקן המשחק",
        "TOP PLAYER SO FAR" to "השחקן הבולט עד עכשיו",
        "Top Players" to "שחקנים מובילים",
        "No scoring yet" to "עוד אין שערים",
        "Scoring, newest first" to "שערים, החדש ראשון",
        "Match Info" to "פרטי המשחק",
        "Head to Head" to "ראש בראש",
        "Line-ups" to "הרכבים",
        "Form" to "כושר",
        "FORM" to "כושר",
        "Stats" to "סטטיסטיקה",
        "Record" to "מאזן",
        "RECORD" to "מאזן",
        "STREAK" to "רצף",
        "RESULTS" to "תוצאות",
        "SCHEDULE" to "לוח משחקים",
        "MATCHES" to "משחקים",
        "TABLE" to "טבלה",
        "PLACE" to "מקום",
        "POINTS" to "נקודות",
        "GOALS" to "שערים",
        "GOAL DIFF" to "הפרש שערים",
        "ASSISTS" to "בישולים",
        "REBOUNDS" to "ריבאונדים",
        "STEALS" to "חטיפות",
        "BLOCKS" to "חסימות",
        "SAVES" to "הצלות",
        "LEADERBOARD" to "טבלת מובילים",
        "FINAL LEADERBOARD" to "טבלת מובילים סופית",
        "RUNNING ORDER" to "סדר הופעה",
        "FIGHT CARD" to "כרטיס הקרבות",
        "DRIVER" to "נהג",
        "BY HALF" to "לפי מחצית",
        "BY PERIOD" to "לפי שליש",
        "BY QUARTER" to "לפי רבע",
        "BY INNING" to "לפי אינינג",
        "Playoffs" to "פלייאוף",
        "Playoff line" to "קו הפלייאוף",
        "Play-In" to "פליי-אין",
        "Live table" to "טבלה חיה",
        "▲▼ places moved" to "▲▼ שינוי מקומות",
        "Clinched" to "הבטיחה",
        "Clinched a playoff place" to "הבטיחה מקום בפלייאוף",
        "Clinched the division" to "זכתה בדיוויזיה",
        "Clinched first in the league" to "הבטיחה מקום ראשון בליגה",
        "Clinched first in the conference" to "הבטיחה מקום ראשון בקונפרנס",
        "In a qualifying place" to "במקום שמעפיל",
        "Can't qualify" to "לא יכולה להעפיל",
        "Made it" to "העפילה",
        "Out of the playoffs" to "מחוץ לפלייאוף",
        "Qualified for the finals" to "העפילה לגמר",
        "Qualified as hosts" to "העפילה כמארחת",
        "Follow a team or a league and its table shows here." to "עקבו אחרי קבוצה או ליגה והטבלה שלה תופיע כאן.",
        "None of your leagues has a table (cups, golf, tennis and fights don't)." to "לאף אחת מהליגות שלך אין טבלה (לגביעים, גולף, טניס וקרבות אין).",
        "Choose Show Scores in the Sports bar to see tables." to "בחרו \"הצג תוצאות\" בסרגל הספורט כדי לראות טבלאות.",
        "Return to Sports Hub and choose Show Scores to see tables." to "חזרו לספורט ובחרו \"הצג תוצאות\" כדי לראות טבלאות.",
        "OK on a team: its card  ·  ◀ ▶ on the leagues: another table" to "OK על קבוצה: הכרטיס שלה  ·  ◀ ▶ על הליגות: טבלה אחרת",
        "Scores are hidden" to "התוצאות מוסתרות",
        "Showing the next match day" to "מוצג יום המשחקים הבא",
        "Nothing coming up yet." to "עוד אין משחקים קרובים.",
        "Nothing from your teams on this day." to "אין משחקים של הקבוצות שלך ביום הזה.",
        "Nothing on right now." to "אין שידור כרגע.",
        "Nothing on this day." to "אין כלום ביום הזה.",
        // Watching and channels
        "Pick a game to see it here" to "בחרו משחק כדי לראות אותו כאן",
        "Pick a game to watch here" to "בחרו משחק לצפייה כאן",
        "OK on a game to watch it here while you browse. Hold OK for its game stats." to "OK על משחק לצפייה כאן תוך כדי גלישה. לחיצה ארוכה על OK לנתוני המשחק.",
        "Hold OK on a game, or open it and pick a channel" to "לחיצה ארוכה על OK על משחק, או פתחו אותו ובחרו ערוץ",
        "OK: game info  ·  Hold OK: watch it in the window" to "OK: פרטי המשחק  ·  לחיצה ארוכה: צפייה בחלון",
        "Add-on stream" to "שידור מתוסף",
        "the next 7 days" to "7 הימים הקרובים",
        "Sort channels" to "מיון ערוצים",
        "No matching channels yet. Open Fix channel to search your guide again or pick a channel by name." to "עוד לא נמצא ערוץ מתאים. פתחו \"תיקון ערוץ\" כדי לחפש שוב במדריך או לבחור ערוץ לפי שם.",
        "Reminder set" to "תזכורת נקבעה",
        "Remind me" to "תזכורת",
        "Auto-switch on" to "מעבר אוטומטי פועל",
        "Auto-switch" to "מעבר אוטומטי",
        "Score alerts on" to "התראות תוצאה פועלות",
        "Score alerts" to "התראות תוצאה",
        "You'll see this game's scores and the final result wherever you are" to "התוצאות והתוצאה הסופית של המשחק יוצגו לך בכל מקום באפליקציה",
        "Watch" to "צפייה",
        "Fix Channel" to "תיקון ערוץ",
        "OK: game info" to "OK: פרטי המשחק",
        "Hold OK: watch it" to "לחיצה ארוכה: צפייה",
        "Hold OK: watch it in the window" to "לחיצה ארוכה: צפייה בחלון",
        "◀ ▶ through a row" to "◀ ▶ מעבר בשורה",
        "OK: game info  ·  Hold OK: watch it" to "OK: פרטי המשחק  ·  לחיצה ארוכה: צפייה",
        "OK · Game info" to "OK · פרטי המשחק",
        "OK · Live table" to "OK · טבלה חיה",
        "Finished  ·  OK: results, highlights and replays" to "הסתיים  ·  OK: תוצאות, תקצירים ושידורים חוזרים",
        "Not found on your channels yet  ·  OK: game page" to "עוד לא נמצא בערוצים שלך  ·  OK: דף המשחק",
        "Not found on your channels yet" to "עוד לא נמצא בערוצים שלך",
        "Open full game page" to "פתיחת דף המשחק המלא",
        "Loading the game's details…" to "טוען את פרטי המשחק…",
        "Nothing more about this game yet." to "עוד אין מידע נוסף על המשחק.",
        "Looking for replays and highlights…" to "מחפש שידורים חוזרים ותקצירים…",
        "Looking through your channels…" to "מחפש בערוצים שלך…",
        "Finding channels for today's games…" to "מחפש ערוצים למשחקי היום…",
        "Finding channels…" to "מחפש ערוצים…",
        "Find Channels" to "חיפוש ערוצים",
        "No channel names match." to "אין ערוצים בשם הזה.",
        "None of your channels or add-ons show this game right now." to "אף ערוץ או תוסף שלך לא משדר את המשחק כרגע.",
        "No other streams for this game right now." to "אין כרגע שידורים אחרים למשחק.",
        "No matched channel" to "לא נמצא ערוץ",
        "No live channels available." to "אין ערוצים חיים זמינים.",
        "Add a playlist in Live TV settings to watch from here." to "הוסיפו רשימת ערוצים בהגדרות Live TV כדי לצפות מכאן.",
        "Add a playlist in Live TV settings to watch games here" to "הוסיפו רשימת ערוצים בהגדרות Live TV כדי לצפות כאן במשחקים",
        "Fix the channel" to "תיקון הערוץ",
        "Fix channel" to "תיקון ערוץ",
        "Pick the right channel…" to "בחירת הערוץ הנכון…",
        "Type part of the channel's name" to "הקלידו חלק משם הערוץ",
        "Channel search failed. Try again." to "חיפוש הערוצים נכשל. נסו שוב.",
        "Channels from" to "ערוצים מ",
        "League Networks" to "ערוצי הליגה",
        "League network" to "ערוץ הליגה",
        "Not found. Choose one under League Networks" to "לא נמצא. בחרו ערוץ תחת \"ערוצי הליגה\"",
        "Not this channel" to "לא הערוץ הזה",
        "Not in this channel's guide" to "לא במדריך של הערוץ הזה",
        "No guide info" to "אין מידע במדריך",
        "Its listing has ended" to "השידור הסתיים במדריך",
        "That channel is no longer available" to "הערוץ כבר לא זמין",
        "Channel is no longer available" to "הערוץ כבר לא זמין",
        "Channel changed; check again" to "הערוץ השתנה, בדקו שוב",
        "Tune the current broadcast. Coverage may have moved on." to "עברו לשידור הנוכחי. ייתכן שהשידור התקדם.",
        "Watch live channel" to "צפייה בערוץ החי",
        "Watch on" to "צפייה ב",
        "Live TV, full screen" to "Live TV במסך מלא",
        "Only games on my channels" to "רק משחקים בערוצים שלי",
        "Playing a channel that isn't showing a game from this page." to "מתנגן ערוץ שלא משדר משחק מהעמוד הזה.",
        "Just this game" to "רק המשחק הזה",
        "All their games" to "כל המשחקים שלהם",
        "It'll switch to the game a minute before it starts" to "המעבר למשחק יהיה דקה לפני שהוא מתחיל",
        "It'll ask before switching" to "תופיע שאלה לפני המעבר",
        "We'll remind you before it starts" to "נזכיר לך לפני שהמשחק מתחיל",
        "Reminder cancelled" to "התזכורת בוטלה",
        "Recording set" to "ההקלטה נקבעה",
        "Recording cancelled" to "ההקלטה בוטלה",
        "Recording is not available" to "הקלטה לא זמינה",
        "Score alerts off for this game" to "התראות התוצאה כבויות למשחק הזה",
        "Score pinned to the corner while you watch" to "התוצאה מוצמדת לפינה בזמן הצפייה",
        "Score unpinned" to "התוצאה כבר לא מוצמדת",
        "Choose a game for this pane first." to "קודם בחרו משחק לחלון הזה.",
        "Add pane" to "הוספת חלון",
        "Remove pane" to "הסרת חלון",
        // Replays and highlights
        "REPLAYS & HIGHLIGHTS" to "שידורים חוזרים ותקצירים",
        "Highlights" to "תקצירים",
        "Game Highlights" to "תקצירי המשחק",
        "Game Highlight" to "תקציר המשחק",
        "Condensed game" to "משחק מקוצר",
        "Condensed" to "מקוצר",
        "Recap" to "סיכום",
        "Replay" to "שידור חוזר",
        "Full game" to "משחק מלא",
        "Play" to "הפעלה",
        "From start" to "מההתחלה",
        "Replay from the start" to "הפעלה מההתחלה",
        "No replay on this channel" to "אין שידור חוזר בערוץ הזה",
        "No replay of this game in your sports add-ons yet." to "עוד אין שידור חוזר של המשחק בתוספי הספורט שלך.",
        "They're often added a few hours after the game ends." to "בדרך כלל הם נוספים כמה שעות אחרי סיום המשחק.",
        "Opening the video…" to "פותח את הסרטון…",
        "That video can't be played right now. Try another one." to "אי אפשר לנגן את הסרטון כרגע. נסו סרטון אחר.",
        "WEEKLY SHOW" to "תוכנית שבועית",
        // Listings and exclusions
        "Event listings" to "רשימת אירועים",
        "Scheduled events" to "אירועים מתוכננים",
        "TV guide listings" to "רשימות מדריך השידורים",
        "From your guide" to "מהמדריך שלך",
        "Excluded guide titles" to "כותרות מוחרגות",
        "Exclude titles…" to "החרגת כותרות…",
        "Exclude a title" to "החרגת כותרת",
        "Edit excluded title" to "עריכת כותרת מוחרגת",
        "Add a title…" to "הוספת כותרת…",
        "Programme title or phrase" to "שם תוכנית או ביטוי",
        "Hide Sports Hub listings whose guide title contains one of these phrases." to "הסתרת שידורים בספורט שהכותרת שלהם מכילה אחד מהביטויים האלה.",
        "Names you follow remain included." to "שמות במעקב ממשיכים להופיע.",
        "Newest first" to "החדש ראשון",
        "Bar darkness" to "כהות הסרגל",
        "Unavailable" to "לא זמין",
        "Not checked" to "לא נבדק",
        "Checking…" to "בודק…",
        "Waiting" to "ממתין",
        "Off" to "כבוי",
        // Countries (league regions)
        "Argentina" to "ארגנטינה", "Austria" to "אוסטריה", "Belgium" to "בלגיה", "Brazil" to "ברזיל",
        "Bulgaria" to "בולגריה", "Chile" to "צ'ילה", "China" to "סין", "Colombia" to "קולומביה",
        "Croatia" to "קרואטיה", "Czechia" to "צ'כיה", "Denmark" to "דנמרק", "Egypt" to "מצרים",
        "Finland" to "פינלנד", "France" to "צרפת", "Germany" to "גרמניה", "Greece" to "יוון",
        "Hungary" to "הונגריה", "Iceland" to "איסלנד", "India" to "הודו", "Israel" to "ישראל",
        "Italy" to "איטליה", "Japan" to "יפן", "Mexico" to "מקסיקו", "New Zealand" to "ניו זילנד",
        "Norway" to "נורווגיה", "Poland" to "פולין", "Portugal" to "פורטוגל", "Qatar" to "קטאר",
        "Romania" to "רומניה", "Russia" to "רוסיה", "Saudi Arabia" to "ערב הסעודית", "Serbia" to "סרביה",
        "Singapore" to "סינגפור", "Slovakia" to "סלובקיה", "Slovenia" to "סלובניה", "South Africa" to "דרום אפריקה",
        "South Korea" to "דרום קוריאה", "Spain" to "ספרד", "Sweden" to "שוודיה", "Switzerland" to "שווייץ",
        "The Netherlands" to "הולנד", "Turkey" to "טורקיה", "Ukraine" to "אוקראינה",
        "United Arab Emirates" to "איחוד האמירויות",
    ).associate { (en, he) -> en.uppercase() to he }
}
