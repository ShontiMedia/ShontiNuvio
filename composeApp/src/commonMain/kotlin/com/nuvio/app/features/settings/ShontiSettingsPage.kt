package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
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
import com.nuvio.app.shonti.ShontiAccountInstaller
import com.nuvio.app.shonti.ShontiBuildService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.nuvio.app.shonti.heEn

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
    var installReport by remember { mutableStateOf<ShontiAccountInstaller.Report?>(null) }
    var installing by remember { mutableStateOf(false) }
    var resetConfirm by remember { mutableStateOf(false) }
    var resetStatus by remember { mutableStateOf<String?>(null) }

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
                    pairMessage = heEn("מחובר! טוען את הבילד עם הדבריד…", "Connected! Loading the build with your debrid…")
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
                    pairMessage = heEn("הקוד פג תוקף. נסו שוב.", "The code expired. Try again.")
                    return@LaunchedEffect
                }
                ShontiBuildService.PairingResult.Pending -> Unit
            }
        }
        pairing = null; pairKind = null
        pairMessage = heEn("הקוד פג תוקף. נסו שוב.", "The code expired. Try again.")
    }

    fun startPairing(kind: PairKind) = run {
        pairMessage = null
        val p = ShontiBuildService.startPairing(gemini = kind == PairKind.Gemini)
        if (p == null) {
            pairMessage = heEn("לא הצלחנו להתחבר לאתר. בדקו את האינטרנט ונסו שוב.", "Could not reach the site. Check your internet and try again.")
        } else {
            pairKind = kind
            pairing = p
            runCatching { uriHandler.openUri(p.url) }
        }
    }

    val builtIn = ShontiBuildService.isBuiltInBuildActive()

    Column(verticalArrangement = Arrangement.spacedBy(if (isTablet) 20.dp else 16.dp)) {
        SettingsSection(title = heEn("הבילד של שונטי", "Shonti build"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = heEn("✨ התקן את שונטי לחשבונך", "✨ Install Shonti to your account"),
                    description = if (installing) {
                        heEn("קורא את הדבריד, הגמיני והטראקט שבאפליקציה…", "Reading the debrid, Gemini and Trakt in the app…")
                    } else {
                        heEn(
                            "לחיצה אחת: קורא את מפתח הדבריד, מפתח הגמיני והטראקט שכבר באפליקציה ומתקין לחשבון את הבילד שמתאים להם. התוספים שלכם נשארים.",
                            "One tap: reads the debrid key, Gemini key and Trakt already in the app and installs the matching build to your account. Your add-ons stay.",
                        )
                    },
                    icon = Icons.Rounded.CloudUpload,
                    enabled = !busy,
                    isTablet = isTablet,
                    onClick = {
                        installReport = null
                        if (!busy) installing = true
                        run {
                            val report = try { ShontiAccountInstaller.installToAccount() } finally { installing = false }
                            debrid = ShontiBuildService.debridManifestUrl
                            subs = ShontiBuildService.subsToken
                            installReport = report
                        }
                    },
                )
                SettingsNavigationRow(
                    title = heEn("מצב הבילד", "Build status"),
                    description = statusText(status, builtIn, debrid != null),
                    icon = Icons.Rounded.Refresh,
                    // Signed in too: reapply() updates only Shonti's add-ons and folders in the account.
                    enabled = !busy,
                    isTablet = isTablet,
                    onClick = { run { ShontiBuildService.reapply() } },
                )
            }
        }

        installReport?.let { r ->
            SettingsGroup(isTablet = isTablet) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (r.ok) heEn("שונטי הותקן", "Shonti installed") else heEn("ההתקנה לא הצליחה, נסו שוב", "The install failed, try again"),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    installReportLines(r).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    TextButton(onClick = { installReport = null }) { Text(heEn("סגירה", "Close")) }
                }
            }
        }

        SettingsSection(title = heEn("דבריד", "Debrid"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                if (debrid == null) {
                    SettingsNavigationRow(
                        title = heEn("חיבור דבריד", "Connect debrid"),
                        description = heEn("בלי דבריד האפליקציה עובדת במסלול החינמי. יש לכם Real-Debrid, TorBox, AllDebrid או Premiumize? נפתח דף באתר, מדביקים שם את מפתח ה-API וחוזרים לכאן.", "Without debrid the app runs on the free track. Have Real-Debrid, TorBox, AllDebrid or Premiumize? A site page opens; paste your API key there and come back."),
                        icon = Icons.Rounded.Star,
                        enabled = !busy && pairing == null,
                        isTablet = isTablet,
                        onClick = { startPairing(PairKind.Debrid) },
                    )
                } else {
                    SettingsNavigationRow(
                        title = heEn("דבריד מחובר", "Debrid connected"),
                        description = heEn("המקורות מגיעים דרך הדבריד שלכם. לחיצה מנתקת וחוזרת למסלול החינמי.", "Sources come through your debrid. Tap to disconnect and go back to the free track."),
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
            SettingsSection(title = heEn("טלגרם", "Telegram"), isTablet = isTablet) {
                SettingsGroup(isTablet = isTablet) {
                    SettingsNavigationRow(
                        title = heEn("חיבור טלגרם", "Connect Telegram"),
                        description = heEn("מקורות צפייה מערוצי טלגרם שאתם חברים בהם. מתחברים עם מספר הטלפון וקוד שמגיע בטלגרם.", "Sources from Telegram channels you're in. Sign in with your phone number and the code Telegram sends."),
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
                            title = heEn("מסך טלגרם", "Telegram screen"),
                            description = heEn("משדרים עכשיו, הסדרות שלי, הערוצים שלי וחיפוש סרטונים, במקום אחד. נפתח גם מכפתור ✈️ למעלה בלייב TV.", "Live now, my series, my channels and video search, in one place. Also opens from the ✈️ button at the top of Live TV."),
                            icon = Icons.Rounded.Send,
                            isTablet = isTablet,
                            onClick = { shontiOpener?.invoke(com.nuvio.app.navigation.TelegramHubRoute()) ?: com.nuvio.app.features.telegram.hub.TelegramHub.requestOpen() },
                        )
                    }
                }
                ShontiTelegramLiveItems(isTablet = isTablet)
            }
        }

        SettingsSection(title = heEn("מוזיקה", "Music"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = heEn("מסך מוזיקה", "Music screen"),
                    description = heEn("המצעד הישראלי והעולמי, חיפוש כל שיר, זמר או אלבום, וניגון ברקע עם מסך נעול. תוספי מוזיקה בפורמט Eclipse, Shonti Music מותקן מראש. נפתח גם מכפתור 🎵 למעלה בלייב TV.", "Israeli and world charts, search any song, artist or album, and background play with the screen locked. Eclipse-format music add-ons, Shonti Music preinstalled. Also opens from the 🎵 button at the top of Live TV."),
                    icon = Icons.Rounded.MusicNote,
                    isTablet = isTablet,
                    onClick = { shontiOpener?.invoke(com.nuvio.app.navigation.MusicHubRoute()) ?: com.nuvio.app.features.music.MusicLibrary.requestOpen() },
                )
            }
        }

        SettingsSection(title = heEn("כתוביות AI בעברית", "Hebrew AI subtitles"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                if (subs == null) {
                    SettingsNavigationRow(
                        title = heEn("מפתח Gemini משלכם", "Your own Gemini key"),
                        description = heEn("במסלול החינמי בלי מפתח מקבלים רק כתוביות שכבר קיימות. עם מפתח Google Gemini חינמי משלכם האפליקציה מתרגמת גם פרקים חדשים, כולל תרגום מהיר, על המפתח שלכם בלבד. בדבריד: התרגומים לא מחכים לתור המשותף. נפתח דף באתר להדבקת המפתח.", "On the free track without a key you get only subtitles that already exist. With your own free Google Gemini key the app also translates new episodes, including quick translation, on your key only. With debrid: translations skip the shared queue. A site page opens to paste the key."),
                        icon = Icons.Rounded.Key,
                        enabled = !busy && pairing == null,
                        isTablet = isTablet,
                        onClick = { startPairing(PairKind.Gemini) },
                    )
                } else {
                    SettingsNavigationRow(
                        title = heEn("מפתח Gemini מחובר", "Gemini key connected"),
                        description = heEn("לחיצה מנתקת את המפתח: הוא נמחק מהשרת שלנו ומתנתק מכל המכשירים.", "Tap to disconnect the key: it is deleted from our server and disconnected on all your devices."),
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
                            text = if (pairKind == PairKind.Gemini) heEn("הדביקו את מפתח ה-Gemini בדף שנפתח", "Paste your Gemini key on the page that opened") else heEn("הדביקו את מפתח הדבריד בדף שנפתח", "Paste your debrid key on the page that opened"),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(text = heEn("הקוד שלכם: ${p.code}", "Your code: ${p.code}"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = heEn("הדף לא נפתח? היכנסו ל-${p.url} ממכשיר כלשהו. האפליקציה תתעדכן לבד ברגע שתסיימו.", "Page didn't open? Go to ${p.url} on any device. The app updates by itself once you're done."),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { runCatching { uriHandler.openUri(p.url) } }) { Text(heEn("פתיחת הדף שוב", "Open the page again")) }
                        TextButton(onClick = { pairing = null; pairKind = null }) { Text(heEn("ביטול", "Cancel")) }
                    }
                    pairMessage?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }

        // Owner 2026-12-20: phone shows only the original Home; the Netflix look code stays in the build, switch hidden.
        if (SHOW_NETFLIX_LOOK_SWITCH) SettingsSection(title = heEn("מסך הבית", "Home screen"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                remember { com.nuvio.app.shonti.ShontiNetflixLook.ensureLoaded() }
                val netflixLook by com.nuvio.app.shonti.ShontiNetflixLook.enabled.collectAsState()
                SettingsSwitchRow(
                    title = heEn("מראה נטפליקס", "Netflix look"),
                    description = heEn(
                        "תמונה גדולה עם נגן והרשימה שלי, כפתורי סדרות / סרטים / קטגוריות למעלה, שורות פוסטרים נקיות, טופ 10 עם מספרים גדולים, וחלון מהיר בלחיצה על פוסטר. כבוי = מסך הבית הרגיל.",
                        "A big billboard with Play and My List, Series / Movies / Categories chips on top, clean poster rows, Top 10 with big numbers and a quick sheet when you tap a poster. Off = the regular Home.",
                    ),
                    checked = netflixLook,
                    isTablet = isTablet,
                    onCheckedChange = { on -> com.nuvio.app.shonti.ShontiNetflixLook.setEnabled(on) },
                )
            }
        }

        // Android tablets only: ShontiNuvio instead of the tablet's own home screen.
        val launcher = com.nuvio.app.shonti.launcher.ShontiLauncher
        if (launcher.isSupported) SettingsSection(title = heEn("מסך הבית", "Home screen"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                val launcherOn by launcher.enabled.collectAsState()
                val launcherIsHome by launcher.isDefaultHome.collectAsState()
                SettingsSwitchRow(
                    title = heEn("שונטי כמסך הבית של הטאבלט (ניסיוני)", "Shonti as the tablet's home screen (experimental)"),
                    description = heEn(
                        "כפתור הבית פותח את שונטי, והאפליקציות של הטאבלט מופיעות בדף הבית. כיבוי מחזיר את מסך הבית הרגיל.",
                        "The Home button opens Shonti, and the tablet's apps show on Home. Off = back to the regular home screen.",
                    ),
                    checked = launcherOn,
                    isTablet = isTablet,
                    onCheckedChange = { on -> launcher.setEnabled(on) },
                )
                if (launcherOn && !launcherIsHome) {
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = heEn("נשאר צעד אחד: לבחור את שונטי", "One step left: choose Shonti"),
                        description = heEn(
                            "הטאבלט עדיין פותח מסך בית אחר. לחצו כאן ובחרו ShontiNuvio כאפליקציית מסך הבית.",
                            "The tablet still opens another home screen. Tap here and choose ShontiNuvio as the Home app.",
                        ),
                        icon = Icons.Rounded.Home,
                        isTablet = isTablet,
                        onClick = { launcher.chooseHomeApp() },
                    )
                }
            }
        }

        SettingsSection(title = heEn("מקורות", "Sources"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                val smartSettings by com.nuvio.app.features.streams.SmartStreamSettingsRepository.state.collectAsState()
                SettingsSwitchRow(
                    title = heEn("איכות מקסימלית קודם", "Max quality first"),
                    description = heEn(
                        "למערכות קולנוע ביתי. הקובץ הכי איכותי מהדבריד שהמכשיר מנגן יופיע ראשון: 4K, אחריו REMUX / BluRay, אחריו Dolby Vision / HDR, אחריו סאונד TrueHD Atmos / DTS-HD MA, IMAX, והקובץ הגדול יותר. משפיע גם על \"ההתאמה הטובה ביותר\" ועל ניגון אוטומטי. כבוי כברירת מחדל.",
                        "For home-cinema setups. The best cached debrid file this device plays comes first: 4K, then REMUX / BluRay, then Dolby Vision / HDR, then TrueHD Atmos / DTS-HD MA sound, IMAX, and the bigger file. Also used by Best match and auto-play. Off by default.",
                    ),
                    checked = smartSettings.maxQualityFirst,
                    isTablet = isTablet,
                    onCheckedChange = { on ->
                        com.nuvio.app.features.streams.SmartStreamSettingsRepository.update { it.copy(maxQualityFirst = on) }
                    },
                )
                SettingsSwitchRow(
                    title = heEn("כרטיסי מקור נקיים", "Clean source cards"),
                    description = heEn(
                        "כל מקור מוצג בכרטיס קצר: איכות, תמונה ושמע, כתוביות וגודל, והחץ פותח את כל הפרטים. המקור המומלץ מופיע בכרטיס \"שונטי בחרה בשבילך\". כיבוי מחזיר את הכרטיסים המלאים. פועל כברירת מחדל.",
                        "Each source is a short card: quality, picture and sound, subtitles and size, and the arrow opens all the details. The recommended source is the \"Shonti picked this for you\" card. Turn off for the full cards. On by default.",
                    ),
                    checked = smartSettings.cleanCards,
                    isTablet = isTablet,
                    onCheckedChange = { on ->
                        com.nuvio.app.features.streams.SmartStreamSettingsRepository.update { it.copy(cleanCards = on) }
                    },
                )
            }
        }

        SettingsSection(title = heEn("תוכן", "Content"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = heEn("שמות ותקצירים בעברית", "Hebrew titles and descriptions"),
                    description = heEn("כבוי = באנגלית", "Off = English"),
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
                    title = heEn("תרגום כל הקטלוגים לעברית", "Translate all catalogs to Hebrew"),
                    description = heEn("שורות מתוספים אחרים (Cinemeta, שירותי סטרימינג, רשימות, אנימה) עם שם ותקציר בעברית מ-TMDB, כשיש", "Rows from other add-ons (Cinemeta, streaming services, lists, anime) with Hebrew titles and descriptions from TMDB, when available"),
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
                    title = heEn("קטלוגי אנימה", "Anime catalogs"),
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

        // ShontiNuvio: back to the settings we recommend (look, player, subtitles), with a confirm.
        SettingsSection(title = heEn("הגדרות מומלצות", "Recommended settings"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = heEn("חזרה להגדרות המומלצות של שונטי", "Reset to Shonti recommended settings"),
                    description = resetStatus ?: heEn(
                        "מראה, נגן, כתוביות ותגיות מקורות חוזרים לברירת המחדל שלנו. תוספים, חשבונות והיסטוריה נשארים",
                        "Look, player, subtitles and source badges back to our defaults. Add-ons, accounts and history stay",
                    ),
                    icon = Icons.Rounded.RestartAlt,
                    isTablet = isTablet,
                    onClick = { if (!busy) resetConfirm = true },
                )
            }
        }
        if (resetConfirm) {
            AlertDialog(
                onDismissRequest = { resetConfirm = false },
                title = { Text(heEn("חזרה להגדרות המומלצות של שונטי", "Reset to Shonti recommended settings")) },
                text = {
                    Text(
                        heEn(
                            "ההגדרות של הפרופיל הזה יחזרו למה ששונטי ממליצה: כתוביות בעברית, דילוג אוטומטי על פתיח, פרק הבא, מראה ונגן. התוספים, התיקיות, החשבונות, הדבריד, טלגרם וההיסטוריה לא משתנים.",
                            "This profile's settings go back to what Shonti recommends: Hebrew subtitles, auto skip intro, next episode, look and player. Your add-ons, folders, accounts, debrid, Telegram and history are not touched.",
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        resetConfirm = false
                        resetStatus = heEn("מתבצע איפוס…", "Resetting…")
                        run {
                            val ok = com.nuvio.app.core.sync.ProfileSettingsSync.resetToShontiDefaults()
                            if (ok) {
                                com.nuvio.app.features.streams.SmartStreamSettingsRepository.update { it.copy(maxQualityFirst = false, cleanCards = true) }
                                com.nuvio.app.shonti.ShontiCatalogTranslator.enabled = true
                                com.nuvio.app.shonti.ShontiNetflixLook.setEnabled(false)
                                com.nuvio.app.features.music.MusicRadio.setAuto(true)
                                catalogHe = true
                            }
                            resetStatus = if (ok) {
                                heEn("בוצע: ההגדרות חזרו להמלצות של שונטי", "Done: settings are back to Shonti recommended")
                            } else {
                                heEn("האיפוס נכשל, נסו שוב", "The reset failed, try again")
                            }
                        }
                    }) { Text(heEn("איפוס", "Reset")) }
                },
                dismissButton = {
                    TextButton(onClick = { resetConfirm = false }) { Text(heEn("ביטול", "Cancel")) }
                },
            )
        }

        SettingsSection(title = heEn("תמיכה", "Support"), isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsNavigationRow(
                    title = heEn("שליחת לוג לתמיכה", "Send log to support"),
                    description = logStatus ?: heEn("שולח את הלוג האחרון של האפליקציה (בלי כתובות, מפתחות ומיילים) ומציג קוד. מסרו את הקוד בקבוצת התמיכה", "Sends the app's latest log (no addresses, keys or emails) and shows a code. Give the code in the support group"),
                    icon = Icons.Rounded.Send,
                    isTablet = isTablet,
                    onClick = {
                        if (logStatus != heEn("שולח…", "Sending…")) {
                            logStatus = heEn("שולח…", "Sending…")
                            logScope.launch {
                                logStatus = when (val r = com.nuvio.app.shonti.ShontiSendLog.send()) {
                                    is com.nuvio.app.shonti.ShontiSendLog.Result.Sent -> heEn("הקוד: ${r.code} · מסרו אותו בקבוצת התמיכה", "Code: ${r.code} · give it in the support group")
                                    else -> heEn("השליחה נכשלה, נסו שוב", "Sending failed, try again")
                                }
                            }
                        }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = heEn("תמיכה בשונטי נוביו", "Support Shonti Nuvio"),
                    description = heEn("לחצו כדי לתרום. פרויקט של אדם אחד, חינם לכולם. כל תרומה עוזרת להחזיק את השרתים ואת הכתוביות בבינה מלאכותית", "Tap to donate. A one-person project, free for everyone. Every donation helps keep the servers and the AI subtitles running"),
                    icon = Icons.Rounded.Favorite,
                    isTablet = isTablet,
                    onClick = { runCatching { uriHandler.openUri("https://shonti-nuvio.dev/support") } },
                )
            }
        }
    }
}

private fun statusText(status: String?, builtIn: Boolean, debrid: Boolean): String = when {
    !builtIn && status?.startsWith("error:") == true -> heEn("מחוברים לחשבון Nuvio. העדכון לא הצליח (${status.removePrefix("error:")}). נסו שוב.", "Signed in to a Nuvio account. The update failed (${status.removePrefix("error:")}). Try again.")
    !builtIn -> heEn("מחוברים לחשבון Nuvio: התוספים שלכם נשארים. לחיצה מעדכנת רק את התוספים והתיקיות של שונטי בחשבון.", "Signed in to a Nuvio account: your add-ons stay. Tap to update only Shonti's add-ons and folders in the account.")
    status == null -> heEn("טוען את הבילד…", "Loading the build…")
    status.startsWith("ok:") -> {
        val count = status.substringAfterLast(':')
        val track = if (debrid) heEn("דבריד", "Debrid") else heEn("חינמי", "free")
        heEn("פעיל (מסלול $track, $count תוספים). לחיצה מרעננת.", "Active ($track track, $count add-ons). Tap to refresh.")
    }
    status == "account" -> heEn("מחוברים לחשבון Nuvio. תוספי שונטי ותיקיותיה עודכנו. לחיצה מרעננת.", "Signed in to a Nuvio account. Shonti's add-ons and folders are up to date. Tap to refresh.")
    else -> heEn("לא הצלחנו לטעון את הבילד (${status.removePrefix("error:")}). לחיצה מנסה שוב.", "Could not load the build (${status.removePrefix("error:")}). Tap to try again.")
}

private fun installReportLines(r: ShontiAccountInstaller.Report): List<String> = buildList {
    add(
        if (r.signedIn) heEn("• הבילד הותקן לחשבון Nuvio המחובר", "• The build was installed to the signed-in Nuvio account")
        else heEn("• לא מחוברים לחשבון Nuvio: הבילד הותקן במכשיר הזה", "• Not signed in to a Nuvio account: the build was installed on this device"),
    )
    val name = r.debridProvider?.let { com.nuvio.app.features.debrid.DebridProviders.displayName(it) }.orEmpty()
    add(
        when {
            r.debridFrom == "linked" -> heEn("• דבריד: מחובר, המקורות דרך הדבריד שלכם", "• Debrid: connected, sources come through your debrid")
            r.debridFrom == "app" -> heEn("• דבריד: נמצא מפתח $name באפליקציה, הבילד עבר למסלול דבריד", "• Debrid: found your $name key in the app, the build moved to the debrid track")
            r.debridProblem != null -> heEn(
                "• דבריד: מפתח ה-$name באפליקציה לא עבד (${problemText(r.debridProblem)}), נשארתם במסלול החינמי",
                "• Debrid: the $name key in the app didn't work (${problemText(r.debridProblem)}), you stay on the free track",
            )
            else -> heEn("• דבריד: לא נמצא מפתח, מסלול חינמי", "• Debrid: no key found, free track")
        },
    )
    add(
        if (r.gemini) heEn("• גמיני: מחובר, כתוביות AI על המפתח שלכם", "• Gemini: connected, AI subtitles on your key")
        else heEn("• גמיני: לא מחובר (אפשר לחבר למטה)", "• Gemini: not connected (you can connect it below)"),
    )
    add(
        if (r.trakt) heEn("• טראקט: מחובר", "• Trakt: connected")
        else heEn("• טראקט: לא מחובר (הגדרות ← שילובים)", "• Trakt: not connected (Settings, Integrations)"),
    )
    if (r.signedIn) add(heEn("• החיבורים מגובים בחשבון וחוזרים לבד במכשיר חדש", "• Your connections are backed up in the account and come back by themselves on a new device"))
}

private fun problemText(reason: String?): String = when (reason) {
    "bad-key" -> heEn("מפתח לא תקין", "invalid key")
    "not-premium" -> heEn("אין מנוי פעיל", "no active subscription")
    "rate-limited" -> heEn("יותר מדי ניסיונות, נסו בעוד כמה דקות", "too many tries, wait a few minutes")
    "network" -> heEn("אין חיבור לאתר", "can't reach the site")
    else -> heEn("הבנייה נכשלה", "the build failed")
}

private const val SHOW_NETFLIX_LOOK_SWITCH = false
