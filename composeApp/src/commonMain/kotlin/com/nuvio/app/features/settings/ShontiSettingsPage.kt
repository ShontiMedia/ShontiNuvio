package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.shonti.ShontiBuildService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ShontiNuvio page (first in Settings): the built-in Shonti build, debrid pairing, Gemini key for AI subtitles,
 * Hebrew/English titles and anime catalogs. Texts are Hebrew on purpose (the app is Hebrew by default).
 */
internal fun LazyListScope.shontiSettingsContent(isTablet: Boolean, onTelegramClick: () -> Unit = {}) {
    item(key = "shonti_page") {
        ShontiSettingsBody(isTablet = isTablet, onTelegramClick = onTelegramClick)
    }
}

private enum class PairKind { Debrid, Gemini }

@Composable
private fun ShontiSettingsBody(isTablet: Boolean, onTelegramClick: () -> Unit) {
    val shontiOpener = com.nuvio.app.LocalShontiScreenOpener.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val status by ShontiBuildService.status.collectAsState()
    var debrid by remember { mutableStateOf(ShontiBuildService.debridManifestUrl) }
    var subs by remember { mutableStateOf(ShontiBuildService.subsToken) }
    var lang by remember { mutableStateOf(ShontiBuildService.metaLanguage) }
    var catalogHe by remember { mutableStateOf(com.nuvio.app.shonti.ShontiCatalogTranslator.enabled) }
    var logStatus by remember { mutableStateOf<String?>(null) }
    val logScope = rememberCoroutineScope()
    var anime by remember { mutableStateOf(ShontiBuildService.animeEnabled) }
    var busy by remember { mutableStateOf(false) }
    var pairKind by remember { mutableStateOf<PairKind?>(null) }
    var pairing by remember { mutableStateOf<ShontiBuildService.Pairing?>(null) }
    var pairMessage by remember { mutableStateOf<String?>(null) }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch { try { block() } finally { busy = false } }
    }

    // Poll the pairing every 3 s until the phone page hands back the debrid add-on or the Gemini token.
    LaunchedEffect(pairing) {
        val p = pairing ?: return@LaunchedEffect
        val until = p.expiresInSeconds.coerceAtLeast(60) * 1000L
        var waited = 0L
        while (waited < until) {
            delay(3_000)
            waited += 3_000
            when (val r = ShontiBuildService.pollPairing(p)) {
                is ShontiBuildService.PairingResult.Ready -> {
                    pairMessage = "מחובר! טוען את הבילד עם הדבריד…"
                    ShontiBuildService.setDebridManifestUrl(r.manifestUrl)
                    debrid = ShontiBuildService.debridManifestUrl
                    pairing = null; pairKind = null; pairMessage = null
                    return@LaunchedEffect
                }
                is ShontiBuildService.PairingResult.SubsReady -> {
                    ShontiBuildService.setSubsToken(r.token)
                    subs = ShontiBuildService.subsToken
                    pairing = null; pairKind = null; pairMessage = null
                    return@LaunchedEffect
                }
                ShontiBuildService.PairingResult.Expired -> {
                    pairing = null; pairKind = null
                    pairMessage = "הקוד פג תוקף. נסו שוב."
                    return@LaunchedEffect
                }
                ShontiBuildService.PairingResult.Pending -> Unit
            }
        }
        pairing = null; pairKind = null
        pairMessage = "הקוד פג תוקף. נסו שוב."
    }

    fun startPairing(kind: PairKind) = run {
        pairMessage = null
        val p = ShontiBuildService.startPairing(gemini = kind == PairKind.Gemini)
        if (p == null) {
            pairMessage = "לא הצלחנו להתחבר לאתר. בדקו את האינטרנט ונסו שוב."
        } else {
            pairKind = kind
            pairing = p
            runCatching { uriHandler.openUri(p.url) }
        }
    }

    val builtIn = ShontiBuildService.isBuiltInBuildActive()

    Column(verticalArrangement = Arrangement.spacedBy(if (isTablet) 20.dp else 16.dp)) {
        SettingsSection(title = "הבילד של שונטי", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = "מצב הבילד",
                    description = statusText(status, builtIn, debrid != null),
                    icon = Icons.Rounded.Refresh,
                    enabled = builtIn && !busy,
                    isTablet = isTablet,
                    onClick = { run { ShontiBuildService.reapply() } },
                )
            }
        }

        SettingsSection(title = "דבריד", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                if (debrid == null) {
                    SettingsNavigationRow(
                        title = "חיבור דבריד",
                        description = "בלי דבריד האפליקציה עובדת במסלול החינמי. יש לכם Real-Debrid, TorBox, AllDebrid או Premiumize? נפתח דף באתר, מדביקים שם את מפתח ה-API וחוזרים לכאן.",
                        icon = Icons.Rounded.Star,
                        enabled = !busy && pairing == null,
                        isTablet = isTablet,
                        onClick = { startPairing(PairKind.Debrid) },
                    )
                } else {
                    SettingsNavigationRow(
                        title = "דבריד מחובר",
                        description = "המקורות מגיעים דרך הדבריד שלכם. לחיצה מנתקת וחוזרת למסלול החינמי.",
                        icon = Icons.Rounded.LinkOff,
                        enabled = !busy,
                        isTablet = isTablet,
                        onClick = {
                            run {
                                ShontiBuildService.setDebridManifestUrl(null)
                                debrid = null
                            }
                        },
                    )
                }
            }
        }

        if (com.nuvio.app.features.telegram.TelegramSourceResolver.isSupported()) {
            SettingsSection(title = "טלגרם", isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsNavigationRow(
                        title = "חיבור טלגרם",
                        description = "מקורות צפייה מערוצי טלגרם שאתם חברים בהם. מתחברים עם מספר הטלפון וקוד שמגיע בטלגרם.",
                        icon = Icons.Rounded.Send,
                        isTablet = isTablet,
                        onClick = onTelegramClick,
                    )
                    // ShontiNuvio: the Telegram screen, once Telegram is connected.
                    val telegramSignedIn by com.nuvio.app.features.telegram.hub.TelegramHub.signedIn
                        .collectAsState(com.nuvio.app.features.telegram.hub.TelegramHub.isSignedIn())
                    if (telegramSignedIn || com.nuvio.app.features.telegram.hub.TelegramHub.isConnected()) {
                        SettingsGroupDivider(isTablet = isTablet)
                        SettingsNavigationRow(
                            title = "מסך טלגרם",
                            description = "משדרים עכשיו, הסדרות שלי, הערוצים שלי וחיפוש סרטונים, במקום אחד. נפתח גם מכפתור ✈️ למעלה בלייב TV.",
                            icon = Icons.Rounded.Send,
                            isTablet = isTablet,
                            onClick = { shontiOpener?.invoke(com.nuvio.app.navigation.TelegramHubRoute()) ?: com.nuvio.app.features.telegram.hub.TelegramHub.requestOpen() },
                        )
                    }
                }
                ShontiTelegramLiveItems(isTablet = isTablet)
            }
        }

        SettingsSection(title = "מוזיקה", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = "מסך מוזיקה",
                    description = "המצעד הישראלי והעולמי, חיפוש כל שיר, זמר או אלבום, וניגון ברקע עם מסך נעול. תוספי מוזיקה בפורמט Eclipse, Shonti Music מותקן מראש. נפתח גם מכפתור 🎵 למעלה בלייב TV.",
                    icon = Icons.Rounded.MusicNote,
                    isTablet = isTablet,
                    onClick = { shontiOpener?.invoke(com.nuvio.app.navigation.MusicHubRoute()) ?: com.nuvio.app.features.music.MusicLibrary.requestOpen() },
                )
            }
        }

        SettingsSection(title = "כתוביות AI בעברית", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                if (subs == null) {
                    SettingsNavigationRow(
                        title = "מפתח Gemini משלכם",
                        description = "במסלול החינמי בלי מפתח מקבלים רק כתוביות שכבר קיימות. עם מפתח Google Gemini חינמי משלכם האפליקציה מתרגמת גם פרקים חדשים, כולל תרגום מהיר, על המפתח שלכם בלבד. בדבריד: התרגומים לא מחכים לתור המשותף. נפתח דף באתר להדבקת המפתח.",
                        icon = Icons.Rounded.Key,
                        enabled = !busy && pairing == null,
                        isTablet = isTablet,
                        onClick = { startPairing(PairKind.Gemini) },
                    )
                } else {
                    SettingsNavigationRow(
                        title = "מפתח Gemini מחובר",
                        description = "לחיצה מנתקת את המפתח.",
                        icon = Icons.Rounded.LinkOff,
                        enabled = !busy,
                        isTablet = isTablet,
                        onClick = {
                            run {
                                ShontiBuildService.setSubsToken(null)
                                subs = null
                            }
                        },
                    )
                }
            }
        }

        val p = pairing
        if (p != null || pairMessage != null) {
            SettingsGroup(isTablet = isTablet) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (p != null) {
                        Text(
                            text = if (pairKind == PairKind.Gemini) "הדביקו את מפתח ה-Gemini בדף שנפתח" else "הדביקו את מפתח הדבריד בדף שנפתח",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(text = "הקוד שלכם: ${p.code}", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "הדף לא נפתח? היכנסו ל-${p.url} ממכשיר כלשהו. האפליקציה תתעדכן לבד ברגע שתסיימו.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { runCatching { uriHandler.openUri(p.url) } }) { Text("פתיחת הדף שוב") }
                        TextButton(onClick = { pairing = null; pairKind = null }) { Text("ביטול") }
                    }
                    pairMessage?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }

        SettingsSection(title = "תוכן", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = "שמות ותקצירים בעברית",
                    description = "כבוי = באנגלית",
                    checked = lang == "he",
                    enabled = !busy,
                    isTablet = isTablet,
                    onCheckedChange = { he ->
                        lang = if (he) "he" else "en"
                        run { ShontiBuildService.setMetaLanguage(lang) }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = "תרגום כל הקטלוגים לעברית",
                    description = "שורות מתוספים אחרים (Cinemeta, שירותי סטרימינג, רשימות, אנימה) עם שם ותקציר בעברית מ-TMDB, כשיש",
                    checked = catalogHe,
                    enabled = lang == "he",
                    isTablet = isTablet,
                    onCheckedChange = { on ->
                        catalogHe = on
                        com.nuvio.app.shonti.ShontiCatalogTranslator.enabled = on
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = "קטלוגי אנימה",
                    checked = anime,
                    enabled = !busy,
                    isTablet = isTablet,
                    onCheckedChange = { on ->
                        anime = on
                        run { ShontiBuildService.setAnimeEnabled(on) }
                    },
                )
            }
        }

        SettingsSection(title = "תמיכה", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = "שליחת לוג לתמיכה",
                    description = logStatus ?: "שולח את הלוג האחרון של האפליקציה (בלי כתובות, מפתחות ומיילים) ומציג קוד. מסרו את הקוד בקבוצת התמיכה",
                    icon = Icons.Rounded.Send,
                    isTablet = isTablet,
                    onClick = {
                        if (logStatus != "שולח…") {
                            logStatus = "שולח…"
                            logScope.launch {
                                logStatus = when (val r = com.nuvio.app.shonti.ShontiSendLog.send()) {
                                    is com.nuvio.app.shonti.ShontiSendLog.Result.Sent -> "הקוד: ${r.code} · מסרו אותו בקבוצת התמיכה"
                                    else -> "השליחה נכשלה, נסו שוב"
                                }
                            }
                        }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = "תמיכה בשונטי נוביו",
                    description = "לחצו כדי לתרום. פרויקט של אדם אחד, חינם לכולם. כל תרומה עוזרת להחזיק את השרתים ואת הכתוביות בבינה מלאכותית",
                    icon = Icons.Rounded.Favorite,
                    isTablet = isTablet,
                    onClick = { runCatching { uriHandler.openUri("https://shonti-nuvio.dev/support") } },
                )
            }
        }
    }
}

private fun statusText(status: String?, builtIn: Boolean, debrid: Boolean): String = when {
    !builtIn && status?.startsWith("error:") == true -> "מחוברים לחשבון Nuvio. העדכון לא הצליח (${status.removePrefix("error:")}). נסו שוב."
    !builtIn -> "מחוברים לחשבון Nuvio: התוספים שלכם נשארים. שינוי הגדרה כאן מעדכן רק את תוספי שונטי בחשבון."
    status == null -> "טוען את הבילד…"
    status.startsWith("ok:") -> {
        val count = status.substringAfterLast(':')
        val track = if (debrid) "דבריד" else "חינמי"
        "פעיל (מסלול $track, $count תוספים). לחיצה מרעננת."
    }
    status == "account" -> "מחוברים לחשבון Nuvio."
    else -> "לא הצלחנו לטעון את הבילד (${status.removePrefix("error:")}). לחיצה מנסה שוב."
}
