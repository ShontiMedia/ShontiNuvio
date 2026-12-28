@file:OptIn(
    androidx.compose.ui.ExperimentalComposeUiApi::class,
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class
)

package com.nuvio.tv.ui.components

import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.derivedFocusRestorer
import com.nuvio.tv.ui.util.contentTextDirection

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.Image
import coil3.compose.AsyncImage
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CardDepthSurface
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.PosterShape

/** How many frames the row tries to put the focus back on a folder. */
private const val FOLDER_FOCUS_ATTEMPTS = 20

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun CollectionRowSection(
    collection: Collection,
    onFolderClick: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    posterCardStyle: PosterCardStyle = PosterCardDefaults.Style,
    focusedItemIndex: Int = -1,
    onItemFocused: (itemIndex: Int) -> Unit = {},
    onFolderFocused: (collection: Collection, folder: CollectionFolder) -> Unit = { _, _ -> },
    entryFocusRequester: FocusRequester? = null,
    rowFocusRequester: FocusRequester = remember { FocusRequester() }
) {
    val currentOnFolderClick by rememberUpdatedState(onFolderClick)
    val currentOnItemFocused by rememberUpdatedState(onItemFocused)
    val currentOnFolderFocused by rememberUpdatedState(onFolderFocused)
    val itemFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var lastRequestedFocusKey by remember { mutableStateOf<String?>(null) }
    var lastFocusedItemIndex by remember { mutableIntStateOf(-1) }
    // ShontiNuvio: the folder the row is being sent back to, until it holds the focus. Focus entering the
    // row lands there, and any other folder it touches on the way is not reported as the viewer's choice.
    var restoringItemIndex by remember {
        mutableIntStateOf(if (focusedItemIndex in collection.folders.indices) focusedItemIndex else -1)
    }
    // Shonti: folder carousel (ShontiFolderCarousel, Shonti page switch).
    val carouselContext = androidx.compose.ui.platform.LocalContext.current
    val carouselOn by remember { com.nuvio.tv.shonti.ShontiFolderCarousel.enabled(carouselContext) }
        .collectAsState()
    val carousel = carouselOn == true
    var rowHasFocus by remember { mutableStateOf(false) }
    val carouselCenter by animateFloatAsState(
        targetValue = lastFocusedItemIndex.coerceAtLeast(0).toFloat(),
        animationSpec = tween(200),
        label = "folderCarousel",
    )
    val cardStyle = remember(posterCardStyle, carousel) {
        if (!carousel) posterCardStyle
        else posterCardStyle.copy(
            width = posterCardStyle.width * com.nuvio.tv.shonti.ShontiFolderCarousel.CARD_SCALE,
            height = posterCardStyle.height * com.nuvio.tv.shonti.ShontiFolderCarousel.CARD_SCALE,
        )
    }

    fun folderFocusKey(index: Int, folder: CollectionFolder): String {
        return "collection_${collection.id}_folder_${folder.id}"
    }

    // The folder that holds the focus, also while restoring.
    var touchedItemIndex by remember { mutableIntStateOf(-1) }

    fun reportFocused(index: Int, folder: CollectionFolder) {
        if (lastFocusedItemIndex != index) {
            lastFocusedItemIndex = index
            currentOnItemFocused(index)
        }
        currentOnFolderFocused(collection, folder)
    }

    // Clean up stale focus requesters when folders change
    LaunchedEffect(collection.folders) {
        val validKeys = collection.folders.mapIndexedTo(mutableSetOf()) { index, folder ->
            folderFocusKey(index, folder)
        }
        itemFocusRequesters.keys.retainAll(validKeys)
        if (lastRequestedFocusKey !in validKeys) {
            lastRequestedFocusKey = null
        }
    }

    // Request focus on the target item when focusedItemIndex is set
    LaunchedEffect(focusedItemIndex, collection.folders) {
        val targetFolder = collection.folders.getOrNull(focusedItemIndex)
        if (targetFolder == null) {
            restoringItemIndex = -1
            lastRequestedFocusKey = null
            return@LaunchedEffect
        }
        val targetKey = folderFocusKey(focusedItemIndex, targetFolder)
        if (lastRequestedFocusKey == targetKey) return@LaunchedEffect
        restoringItemIndex = focusedItemIndex
        val requester = itemFocusRequesters.getOrPut(targetKey) { FocusRequester() }
        withFrameNanos { }
        for (attempt in 0 until FOLDER_FOCUS_ATTEMPTS) {
            withFrameNanos { }
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == focusedItemIndex }) {
                listState.scrollToItem(focusedItemIndex)
                continue
            }
            runCatching { requester.requestFocus() }
            if (rowHasFocus && touchedItemIndex == focusedItemIndex) {
                lastRequestedFocusKey = targetKey
                break
            }
        }
        restoringItemIndex = -1
        // The target never took the focus: the folder that did is the one to remember.
        if (lastRequestedFocusKey != targetKey && rowHasFocus) {
            collection.folders.getOrNull(touchedItemIndex)?.let { reportFocused(touchedItemIndex, it) }
        }
    }

    val currentReportFocused by rememberUpdatedState(::reportFocused)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.md),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = collection.title,
                style = MaterialTheme.typography.headlineMedium.copy(
                    textDirection = collection.title.contentTextDirection()
                ),
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (carousel && collection.folders.size > 1) {
                Text(
                    text = "${lastFocusedItemIndex.coerceAtLeast(0) + 1} / ${collection.folders.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = NuvioTheme.colors.TextSecondary,
                )
            }
        }

        val density = LocalDensity.current
        val defaultBringIntoViewSpec = LocalBringIntoViewSpec.current
        val layoutDirection = LocalLayoutDirection.current
        val isRtl = layoutDirection == LayoutDirection.Rtl
        val horizontalBringIntoViewSpec = remember(density, defaultBringIntoViewSpec, isRtl, carousel) {
            val startPx = with(density) { NuvioTheme.spacing.xxxl.roundToPx() }
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            object : BringIntoViewSpec {
                override val scrollAnimationSpec: AnimationSpec<Float> =
                    defaultBringIntoViewSpec.scrollAnimationSpec
                override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                    // Carousel: the focused folder goes to the middle (same sign rule in both directions).
                    if (carousel) return offset + size / 2f - containerSize / 2f
                    val childSize = kotlin.math.abs(size)
                    if (isRtl) {
                        val childSmallerThanParent = childSize <= containerSize
                        val initialTarget = containerSize - startPx.toFloat()
                        val targetForTrailingEdge =
                            if (childSmallerThanParent && initialTarget < childSize) {
                                childSize
                            } else {
                                initialTarget
                            }
                        return (offset + size) - targetForTrailingEdge
                    } else {
                        val target = startPx.toFloat()
                        val space = containerSize - target
                        val leading = if (childSize <= containerSize && space < childSize) containerSize - childSize else target
                        return offset - leading
                    }
                }
            }
        }

        CompositionLocalProvider(LocalBringIntoViewSpec provides horizontalBringIntoViewSpec) {
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(rowFocusRequester)
                    .derivedFocusRestorer {
                        val visibleIndices = listState.layoutInfo.visibleItemsInfo.map { it.index }
                        val restoreIdx = restoringItemIndex.takeIf { it in visibleIndices }
                            ?: lastFocusedItemIndex.takeIf { it in visibleIndices }
                            ?: visibleIndices.firstOrNull()
                        restoreIdx?.let { index ->
                            collection.folders.getOrNull(index)?.let { folder ->
                                itemFocusRequesters[folderFocusKey(index, folder)]
                            }
                        }
                            ?: FocusRequester.Default
                    }
                    .focusGroup()
                    .onFocusChanged { rowHasFocus = it.hasFocus },
                contentPadding = PaddingValues(start = NuvioTheme.spacing.xxxl, end = 200.dp),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
            ) {
                itemsIndexed(
                    items = collection.folders,
                    key = { index, folder -> folderFocusKey(index, folder) },
                    contentType = { _, _ -> "collection_folder" }
                ) { index, folder ->
                    val isEntryTarget by remember(entryFocusRequester, index) {
                        derivedStateOf {
                            val targetIndex = if (lastFocusedItemIndex >= 0) {
                                lastFocusedItemIndex
                            } else {
                                0
                            }
                            entryFocusRequester != null && index == targetIndex
                        }
                    }

                    FolderCard(
                        folder = folder,
                        collection = collection,
                        posterCardStyle = cardStyle,
                        onClick = remember(collection.id, folder.id) { { currentOnFolderClick(collection.id, folder.id) } },
                        onFocused = remember(index, folder.id) {
                            {
                                touchedItemIndex = index
                                val target = restoringItemIndex
                                if (target < 0 || target == index) currentReportFocused(index, folder)
                            }
                        },
                        modifier = (if (isEntryTarget) Modifier.focusRequester(entryFocusRequester!!) else Modifier)
                            .then(
                                if (!carousel) Modifier
                                else Modifier.graphicsLayer {
                                    // Flat while the row isn't in focus; around the focused folder otherwise.
                                    val d = if (rowHasFocus) (index - carouselCenter).coerceIn(-3f, 3f) else 0f
                                    val distance = kotlin.math.abs(d)
                                    val scale = 1f - 0.09f * distance.coerceAtMost(1.6f)
                                    scaleX = scale
                                    scaleY = scale
                                    cameraDistance = 10f * this.density
                                    rotationY = (if (isRtl) 12f else -12f) * d.coerceIn(-1f, 1f)
                                    alpha = 1f - 0.2f * distance.coerceAtMost(2f)
                                }
                            ),
                        focusRequester = itemFocusRequesters.getOrPut(
                            folderFocusKey(index, folder)
                        ) { FocusRequester() }
                    )
                }
            }
        } // CompositionLocalProvider
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun FolderCard(
    folder: CollectionFolder,
    collection: Collection,
    posterCardStyle: PosterCardStyle,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() }
) {
    val tileWidth: Dp
    val tileHeight: Dp
    var isFocused by remember { mutableStateOf(false) }
    when (folder.tileShape) {
        PosterShape.POSTER -> { tileWidth = posterCardStyle.width; tileHeight = posterCardStyle.height }
        PosterShape.LANDSCAPE -> { tileWidth = posterCardStyle.width * (16f / 9f); tileHeight = posterCardStyle.width }
        PosterShape.SQUARE -> { tileWidth = posterCardStyle.width; tileHeight = posterCardStyle.width }
    }

    val shape = RoundedCornerShape(posterCardStyle.cornerRadius)
    val cardDepthStyle = LocalCardDepthStyle.current
    val activeImageUrl = collectionFolderCardImageUrl(folder, isFocused)
    val coverRequest = rememberCollectionFolderCover(activeImageUrl)
    val loadedCover = remember(activeImageUrl) { mutableStateOf<Image?>(null) }
    var coverFailed by remember(activeImageUrl) { mutableStateOf(false) }
    val cardGlow = rememberArtworkBackedCardGlow(
        cover = loadedCover.value,
        isFocused = isFocused,
        fallbackSeed = "${collection.title}:${folder.title}:${folder.coverEmoji.orEmpty()}",
        enabled = collection.focusGlowEnabled
    )

    Card(
        onClick = onClick,
        modifier = modifier
            .width(tileWidth)
            .height(tileHeight)
            .focusRequester(focusRequester)
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            },
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundCard,
            focusedContainerColor = NuvioTheme.colors.BackgroundCard
        ),
        border = CardDefaults.border(
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(posterCardStyle.focusedBorderWidth),
                shape = shape
            )
        ),
        scale = CardDefaults.scale(focusedScale = posterCardStyle.focusedScale),
        glow = cardGlow
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .nuvioCardDepth(
                    shape = shape,
                    surface = CardDepthSurface.POSTERS,
                    style = cardDepthStyle
                )
        ) {
            if (coverRequest != null) {
                AsyncImage(
                    model = coverRequest,
                    contentDescription = if (folder.hideTitle) folder.title else null,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape),
                    contentScale = ContentScale.FillBounds,
                    onSuccess = {
                        coverFailed = false
                        loadedCover.value = it.result.image
                    },
                    onError = { coverFailed = true }
                )
                // With a visible title the name is already on the tile.
                val coverLate = rememberCardPictureLate(activeImageUrl, loaded = loadedCover.value != null, enabled = folder.hideTitle)
                if ((coverFailed || coverLate) && folder.hideTitle) {
                    CollectionFolderCoverFallback(title = folder.title)
                }
            } else if (!folder.coverEmoji.isNullOrBlank()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = folder.coverEmoji,
                        fontSize = 48.sp
                    )
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = folder.title.take(2).uppercase(),
                        style = MaterialTheme.typography.headlineLarge,
                        color = NuvioTheme.colors.TextSecondary
                    )
                }
            }

            // GIF overlay: show on top of cover image or emoji, visible only once loaded
            val focusGifUrl = if (
                isFocused && folder.focusGifEnabled && !com.nuvio.tv.core.device.DeviceMemoryTier.isConstrained
            ) folder.focusGifUrl else null
            if (!focusGifUrl.isNullOrBlank()) {
                var gifLoaded by remember(focusGifUrl) { mutableStateOf(false) }
                val gifAlpha by animateFloatAsState(
                    targetValue = if (gifLoaded) 1f else 0f,
                    animationSpec = tween(durationMillis = 200),
                    label = "gifFadeIn"
                )
                AsyncImage(
                    model = focusGifUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .graphicsLayer { alpha = gifAlpha },
                    contentScale = ContentScale.FillBounds,
                    onSuccess = { gifLoaded = true }
                )
            }

            if (!folder.hideTitle) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(NuvioTheme.spacing.sm),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = folder.title,
                        style = MaterialTheme.typography.labelMedium.copy(
                            textDirection = folder.title.contentTextDirection()
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
