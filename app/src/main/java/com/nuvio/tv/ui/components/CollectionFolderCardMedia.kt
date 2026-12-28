package com.nuvio.tv.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.request.ImageRequest
import com.nuvio.tv.core.image.collectionCover
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.contentTextDirection
import kotlinx.coroutines.delay

fun collectionFolderCardImageUrl(
    folder: CollectionFolder,
    isFocused: Boolean
): String? {
    // GIF URL is only used as an animated overlay on focus (when focusGifEnabled is true).
    // When focusGifEnabled is off, fall back to cover image only — don't use the GIF
    // as a static poster since it would still animate via Coil's GIF decoder.
    return firstNonBlank(folder.coverImageUrl)
}

@Composable
internal fun rememberCollectionFolderCover(url: String?): ImageRequest? {
    val context = LocalContext.current
    return remember(context, url) {
        url?.let { ImageRequest.Builder(context).data(it).collectionCover().build() }
    }
}

/** A picture that is already stored shows within this time, so the name doesn't flash first. */
private const val CARD_NAME_DELAY_MS = 1_000L

/**
 * ShontiNuvio: whether a card still has no picture after a second, so its name should stand in for it. On a slow
 * connection a card without a label used to stay an empty tile, for more than a minute, until its picture arrived.
 *
 * @param key what the card is loading; a new one starts the wait again
 * @param enabled false for a card that shows its name anyway
 */
@Composable
internal fun rememberCardPictureLate(key: Any?, loaded: Boolean, enabled: Boolean): Boolean {
    var waited by remember(key) { mutableStateOf(false) }
    val waiting = enabled && !loaded && !waited
    LaunchedEffect(key, waiting) {
        if (!waiting) return@LaunchedEffect
        delay(CARD_NAME_DELAY_MS)
        waited = true
    }
    return enabled && !loaded && waited
}

/**
 * Shown in place of a folder cover that is late, or could not be loaded: a dead link, or a path that only exists
 * inside another app (file:///android_asset/...). Without it a folder with a hidden title is a blank tile.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun CollectionFolderCoverFallback(title: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(NuvioTheme.spacing.sm),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(
                textDirection = title.contentTextDirection()
            ),
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

private fun firstNonBlank(vararg candidates: String?): String? {
    return candidates.firstOrNull { !it.isNullOrBlank() }?.trim()
}
