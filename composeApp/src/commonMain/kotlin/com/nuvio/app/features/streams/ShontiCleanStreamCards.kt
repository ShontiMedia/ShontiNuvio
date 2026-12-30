package com.nuvio.app.features.streams

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.shonti.heEn
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.shonti_cat
import nuvio.composeapp.generated.resources.streams_last_used
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Shonti "clean sources screen" (owner pick 2026-12-25, option C): a source card shows the quality, picture and
 * sound, the Hebrew subtitles line and the size; everything else opens with the arrow. The recommended source
 * is one card in Shonti's own voice. Only the look: the order of the list is not decided here.
 */
internal object ShontiCleanCards {
    private const val GB = 1_000_000_000L

    private fun allText(stream: StreamItem): String =
        listOfNotNull(stream.name, stream.title, stream.description).joinToString("\n")

    /** The subtitles line of a card, or nothing when the source says nothing about Hebrew. */
    fun subsLine(stream: StreamItem): String? {
        val text = allText(stream)
        return when {
            text.contains("מדובב") || text.contains("דיבוב") -> heEn("מדובב לעברית", "Hebrew dubbed")
            text.contains("כתוביות שונטי מוכנות") -> heEn("כתוביות בעברית מוכנות", "Hebrew subtitles ready")
            text.contains("כתוביות מובנות") -> heEn("כתוביות מובנות בקובץ", "Hebrew subtitles in the file")
            else -> null
        }
    }

    /** The same fact, said the way Shonti says it on the recommended card. */
    fun subsReason(stream: StreamItem): String? {
        val text = allText(stream)
        return when {
            text.contains("מדובב") || text.contains("דיבוב") -> heEn("מדובב לעברית", "Dubbed in Hebrew")
            text.contains("כתוביות שונטי מוכנות") -> heEn("כתוביות בעברית כבר מחכות", "Hebrew subtitles are already waiting")
            text.contains("כתוביות מובנות") -> heEn("כתוביות בעברית בתוך הקובץ", "Hebrew subtitles inside the file")
            else -> null
        }
    }

    fun audioLabel(audio: SmartAudio): String = when (audio) {
        SmartAudio.ATMOS -> "Atmos"
        SmartAudio.DOLBY_DIGITAL -> "Dolby Digital"
        SmartAudio.DTS_TRUEHD -> "DTS / TrueHD"
        SmartAudio.STEREO -> heEn("שמע סטריאו", "Stereo")
    }

    private fun bestAudio(info: SmartStreamInfo): SmartAudio? =
        listOf(SmartAudio.ATMOS, SmartAudio.DTS_TRUEHD, SmartAudio.DOLBY_DIGITAL, SmartAudio.STEREO)
            .firstOrNull { it in info.audio }

    /** Picture and sound in one short line, e.g. "Dolby Vision · Atmos". */
    fun headline(stream: StreamItem, info: SmartStreamInfo): String =
        listOfNotNull(info.hdr?.label, bestAudio(info)?.let(::audioLabel))
            .joinToString(" · ")
            .ifBlank { info.source?.label ?: stream.addonName }

    /** One short human hint for a card, or nothing. [best] is the recommended source. */
    fun hint(info: SmartStreamInfo, best: SmartStreamInfo?): String? {
        val size = info.sizeBytes
        val bestSize = best?.sizeBytes
        return when {
            info.instant == SmartInstant.NO -> heEn("לא מתחיל מיד, צריך להמתין", "Does not start right away")
            info.resolution == SmartResolution.UHD4K && size != null && size >= 40 * GB ->
                heEn("איכות מקסימלית, לקולנוע ביתי", "Maximum quality, for a home cinema")
            info.resolution == SmartResolution.UHD4K -> heEn("הכי חד, לטלוויזיה גדולה", "Sharpest, for a big TV")
            size != null && size < 4 * GB -> heEn("חסכוני בגלישה", "Light on data")
            size != null && bestSize != null && size * 4 < bestSize * 3 ->
                heEn("קל יותר, לאינטרנט איטי", "Lighter, for a slow connection")
            else -> null
        }
    }

    private val fileTypeRegex = Regex("""\.(mkv|mp4|avi|m4v|mov|webm|ts|wmv)\b""", RegexOption.IGNORE_CASE)

    /** "MKV", "MP4"... from the file name the source gives, or nothing. */
    fun fileType(stream: StreamItem): String? {
        val text = listOfNotNull(stream.behaviorHints.filename, stream.title, stream.description, stream.name)
            .joinToString("\n")
        return fileTypeRegex.find(text)?.groupValues?.get(1)?.uppercase()
    }

    /** What a card shows, as one string: two sources with the same one look identical in the list. */
    private fun looks(stream: StreamItem): String {
        val info = SmartStreamQuality.cached(stream)
        return listOf(
            stream.addonName, info.resolution?.label, headline(stream, info), subsLine(stream),
            info.sizeBytes?.let(::formatSmartSize), fileType(stream),
        ).joinToString("|")
    }

    /** For sources that look the same as an earlier one: its number among them (2, 3...). The first gets none. */
    fun copyNumbers(streams: List<StreamItem>): Map<StreamItem, Int> {
        val seen = HashMap<String, Int>()
        val out = HashMap<StreamItem, Int>()
        streams.forEach { stream ->
            if (stream in out) return@forEach
            val n = (seen[looks(stream)] ?: 0) + 1
            seen[looks(stream)] = n
            if (n > 1) out[stream] = n
        }
        return out
    }

    private fun isDubbed(stream: StreamItem): Boolean = allText(stream).let { it.contains("מדובב") || it.contains("דיבוב") }

    private fun languageName(code: String): String = when (code) {
        "he" -> heEn("עברית", "Hebrew")
        "en" -> heEn("אנגלית", "English")
        "ru" -> heEn("רוסית", "Russian")
        "uk" -> heEn("אוקראינית", "Ukrainian")
        "fr" -> heEn("צרפתית", "French")
        "es" -> heEn("ספרדית", "Spanish")
        "de" -> heEn("גרמנית", "German")
        "it" -> heEn("איטלקית", "Italian")
        "ar" -> heEn("ערבית", "Arabic")
        "pt" -> heEn("פורטוגזית", "Portuguese")
        "ja" -> heEn("יפנית", "Japanese")
        "ko" -> heEn("קוריאנית", "Korean")
        "zh" -> heEn("סינית", "Chinese")
        "hi" -> heEn("הינדי", "Hindi")
        "tr" -> heEn("טורקית", "Turkish")
        "pl" -> heEn("פולנית", "Polish")
        else -> code.uppercase()
    }

    fun detailRows(stream: StreamItem, info: SmartStreamInfo): List<Pair<String, String>> = buildList {
        val picture = listOfNotNull(
            info.resolution?.label,
            info.hdr?.label,
            info.codec?.takeIf { it != SmartCodec.OTHER }?.label,
        ).joinToString(", ")
        if (picture.isNotBlank()) add(heEn("תמונה", "Picture") to picture)
        val audio = info.audio.joinToString(", ") { audioLabel(it) }
        if (audio.isNotBlank()) add(heEn("שמע", "Sound") to audio)
        info.source?.let { add(heEn("מקור", "Source") to it.label) }
        // Hebrew is read from the whole source text and also turns up for Hebrew subtitles only, so it is listed
        // as a language of the file only when the source says it is dubbed.
        val languages = info.languages.codes.filter { it != "he" || isDubbed(stream) }.joinToString(", ") { languageName(it) }
        if (languages.isNotBlank()) add(heEn("שפות", "Languages") to languages)
        add(heEn("הגיע מ", "From") to stream.addonName)
        when (info.instant) {
            SmartInstant.YES -> add(heEn("התחלה", "Start") to heEn("מתחיל מיד", "Starts right away"))
            SmartInstant.NO -> add(heEn("התחלה", "Start") to heEn("צריך להמתין", "Needs a wait"))
            SmartInstant.UNKNOWN -> Unit
        }
        info.sizeBytes?.let { add(heEn("גודל", "Size") to formatSmartSize(it)) }
    }

    /** Up to three plain reasons for the recommended card. */
    @Composable
    fun reasons(best: SmartPick): List<String> {
        val out = mutableListOf<String>()
        if (best.reasons.any { it is SmartReason.SharpestForScreen }) {
            out += heEn("מתאים בדיוק למסך שלך", "Just right for your screen")
        }
        if (best.reasons.any { it is SmartReason.Instant }) {
            out += heEn("מתחיל מיד, בלי המתנה", "Starts right away, no waiting")
        }
        subsReason(best.stream)?.let { out += it }
        for (reason in best.reasons) {
            if (out.size >= 3) break
            if (reason is SmartReason.SharpestForScreen || reason is SmartReason.Instant) continue
            // "Hebrew audio" was shown on files that only carry Hebrew subtitles (the language is read from the
            // whole source text). Hebrew sound is claimed only for a dubbed file, and that line is already above.
            if (reason is SmartReason.PreferredLanguage && reason.code == "he") continue
            out += smartReasonText(reason)
        }
        return out.take(3)
    }
}

@Composable
internal fun ShontiCat(size: Int, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(Res.drawable.shonti_cat),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(Color.White),
    )
}

/** The recommended source, as one card: "Shonti picked this for you". */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShontiPickCard(
    best: SmartPick,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvio.colors
    val shape = RoundedCornerShape(20.dp)
    val info = best.info
    val reasons = ShontiCleanCards.reasons(best)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(listOf(colors.accent, lerp(colors.accent, Color(0xFF3B5BDB), 0.55f))),
            )
            .combinedClickable(onClick = onPlay, onLongClick = onLongPress)
            .padding(horizontal = 15.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            ShontiCat(size = 32)
            Text(
                text = heEn("שונטי בחרה בשבילך", "Shonti picked this for you"),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onAccent,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Box(
                modifier = Modifier.size(52.dp).clip(CircleShape).background(colors.onAccent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = heEn("ניגון", "Play"),
                    tint = colors.accent,
                    modifier = Modifier.size(30.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = listOfNotNull(info.resolution?.label, info.sizeBytes?.let(::formatSmartSize))
                        .joinToString(" · ")
                        .ifBlank { best.stream.streamLabel },
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.onAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = ShontiCleanCards.headline(best.stream, info),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onAccent.copy(alpha = 0.88f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (reasons.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                reasons.forEach { reason ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            tint = colors.onAccent.copy(alpha = 0.9f),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onAccent,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.onAccent.copy(alpha = 0.19f)))
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = heEn("לא מתאים? יש עוד למטה", "Not for you? More below"),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onAccent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onDetails)
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = heEn("פרטים", "Details"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onAccent,
                )
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** "Shonti found you N sources", in place of the technical count line. */
@Composable
internal fun ShontiFoundLine(shown: Int, total: Int, order: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.nuvio.colors
    val text = if (shown < total) {
        heEn("שונטי מציגה $shown מתוך $total מקורות · $order", "Shonti shows $shown of $total sources · $order")
    } else {
        heEn("שונטי מצאה לך $total מקורות · $order", "Shonti found you $total sources · $order")
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        ShontiCat(size = 20)
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One source in the list. A tap plays it, the arrow opens the full details, a long press keeps its menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShontiCleanStreamCard(
    stream: StreamItem,
    bestInfo: SmartStreamInfo?,
    enabled: Boolean,
    copyNumber: Int? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.nuvio.colors
    val shape = RoundedCornerShape(14.dp)
    val info = remember(stream) { SmartStreamQuality.cached(stream) }
    var open by remember(stream) { mutableStateOf(false) }
    val lastUsed = LocalLastUsedStream.current(stream)
    val highlight = LocalStreamHighlight.current(stream)
    val subs = ShontiCleanCards.subsLine(stream)
    val hint = ShontiCleanCards.hint(info, bestInfo)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .ambientLiquidGlass(
                shape = shape,
                tint = StreamGlassTint,
                fallback = Color.White.copy(alpha = 0.05f),
                blurRadius = 18.dp,
                staticFromBackdrop = true,
            )
            .then(
                if (lastUsed) Modifier.border(1.dp, colors.accent.copy(alpha = 0.52f), shape) else Modifier,
            )
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = 14.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = info.resolution?.label.orEmpty(),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 19.sp),
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.widthIn(min = 62.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ShontiCleanCards.headline(stream, info),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subs != null) {
                    Text(
                        text = subs,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // The same file can come from two add-ons: the add-on's name tells the two cards apart.
                val headline = ShontiCleanCards.headline(stream, info)
                // With the file type, so the same film as mp4 and as mkv does not look like one card twice, and
                // "אפשרות 2" for a card that would otherwise look the same as an earlier one. The add-on's name is
                // left out here only when it already is the line above.
                val sourceLine = listOfNotNull(
                    stream.addonName.takeIf { it.isNotBlank() && it != headline },
                    ShontiCleanCards.fileType(stream),
                    copyNumber?.let { heEn("אפשרות $it", "Option $it") },
                ).joinToString(" · ")
                if (sourceLine.isNotBlank()) {
                    Text(
                        text = sourceLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val tag = when {
                    lastUsed -> stringResource(Res.string.streams_last_used)
                    highlight != null -> highlight
                    else -> hint
                }
                if (tag != null) {
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.accent.copy(alpha = if (lastUsed) 0.55f else 0.22f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            info.sizeBytes?.let { size ->
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formatSmartSize(size),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable { open = !open },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (open) heEn("סגירת הפרטים", "Hide details") else heEn("כל הפרטים", "All details"),
                    tint = colors.textMuted,
                    modifier = Modifier.size(22.dp).rotate(if (open) 180f else 0f),
                )
            }
        }
        AnimatedVisibility(visible = open) {
            Column(modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.09f)))
                Spacer(modifier = Modifier.height(8.dp))
                ShontiCleanCards.detailRows(stream, info).forEach { (label, value) ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                            modifier = Modifier.width(78.dp),
                        )
                        Text(
                            text = value,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                val original = listOfNotNull(stream.name, stream.description ?: stream.title)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
                if (original.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = original,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 16.sp),
                        color = colors.textMuted,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accent)
                        .clickable(enabled = enabled, onClick = onClick),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = heEn("הפעלת המקור הזה", "Play this source"),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onAccent,
                    )
                }
            }
        }
    }
}
