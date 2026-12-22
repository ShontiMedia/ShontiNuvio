package com.nuvio.app.features.home.netflix

import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.rememberArtworkDominantColor
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.library.LocalLibraryMembershipLookup
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.shonti.heEn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * ShontiNuvio "Netflix look" for the phone Home (owner 2026-12-20, mockup in project files
 * phone-netflix-look/mockup-2026-12-20.png). Same idea as the TV app's reshaped/netflix Home: the artwork
 * carries the colour, everything else is black, white and grey. Switch: ShontiNetflixLook (Shonti settings page).
 */

internal object NetflixPhoneTokens {
    val page = Color(0xFF000000)
    val textPrimary = Color(0xFFFFFFFF)
    val textSecondary = Color(0xFFBDBDBD)
    val rating = Color(0xFF46D369)
    val progress = Color(0xFFE50914)
    val placeholder = Color(0xFF1A1A1A)
    val sheet = Color(0xFF2A2A2A)
    val pageStart = 14.dp
    val tileGap = 7.dp
    val tileCorner = 5.dp
    val chipBarHeight = 48.dp
}

/** Which part of Home the top chips show. */
internal enum class NetflixHomeFilter { ALL, SERIES, MOVIES }

internal fun NetflixHomeFilter.allows(type: String): Boolean = when (this) {
    NetflixHomeFilter.ALL -> true
    NetflixHomeFilter.SERIES -> type.isSeriesType()
    NetflixHomeFilter.MOVIES -> type.equals("movie", ignoreCase = true)
}

private fun String.isSeriesType(): Boolean =
    equals("series", ignoreCase = true) || equals("tv", ignoreCase = true) || equals("anime", ignoreCase = true)

/** A row counts as Top 10 when its catalog or title says so; it is drawn with the big numbers. */
internal fun HomeCatalogSection.isNetflixTop10(): Boolean {
    val catalogId = (target as? CatalogTarget.Addon)?.catalogId.orEmpty()
    if (catalogId.contains("top10", ignoreCase = true) || catalogId.contains("top-10", ignoreCase = true)) return true
    val t = title.lowercase()
    return t.contains("top 10") || t.contains("טופ 10") || t.contains("top10")
}

/** Our Netflix Top 10 catalogs are a countdown (place 10 first), so their numbers count down too. */
private fun HomeCatalogSection.top10CountsDown(): Boolean =
    (target as? CatalogTarget.Addon)?.catalogId?.startsWith("shonti.netflix-top10", ignoreCase = true) == true

/** "ע3 פ5" / "S3:E5". */
internal fun episodeLabel(season: Int?, episode: Int?): String? {
    if (season == null || episode == null) return null
    return heEn("ע$season פ$episode", "S$season:E$episode")
}

private val YEAR = Regex("""(19|20)\d{2}""")

// ---------------------------------------------------------------------------------------------------------------
// Top bar: brand + type chips, pinned over the list; turns solid black once the billboard scrolls away.
// ---------------------------------------------------------------------------------------------------------------

@Composable
internal fun NetflixTopBar(
    filter: NetflixHomeFilter,
    solid: Boolean,
    collections: List<Collection>,
    onFilterChange: (NetflixHomeFilter) -> Unit,
    onFolderClick: ((collectionId: String, folderId: String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val background by animateColorAsState(
        targetValue = if (solid) NetflixPhoneTokens.page.copy(alpha = 0.94f) else Color.Transparent,
        animationSpec = tween(220),
        label = "netflix_top_bar",
    )
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                if (solid) {
                    Brush.verticalGradient(listOf(background, background))
                } else {
                    Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent))
                },
            )
            .padding(top = statusTop),
    ) {
        Text(
            text = heEn("שונטי", "Shonti"),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
            color = Color(0xFFC78BFF),
            fontSize = 24.sp,
            fontWeight = FontWeight.Black,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(NetflixPhoneTokens.chipBarHeight)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = NetflixPhoneTokens.pageStart),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (filter != NetflixHomeFilter.ALL) {
                NetflixChip(icon = Icons.Rounded.Close, onClick = { onFilterChange(NetflixHomeFilter.ALL) })
            }
            if (filter != NetflixHomeFilter.MOVIES) {
                NetflixChip(
                    text = heEn("סדרות", "Series"),
                    selected = filter == NetflixHomeFilter.SERIES,
                    onClick = { onFilterChange(NetflixHomeFilter.SERIES) },
                )
            }
            if (filter != NetflixHomeFilter.SERIES) {
                NetflixChip(
                    text = heEn("סרטים", "Movies"),
                    selected = filter == NetflixHomeFilter.MOVIES,
                    onClick = { onFilterChange(NetflixHomeFilter.MOVIES) },
                )
            }
            val folders = remember(collections) {
                collections.flatMap { collection -> collection.folders.map { folder -> Triple(collection, folder.id, folder.title) } }
            }
            if (folders.isNotEmpty() && onFolderClick != null) {
                var open by remember { mutableStateOf(false) }
                Box {
                    NetflixChip(
                        text = heEn("קטגוריות", "Categories"),
                        trailingIcon = Icons.Rounded.KeyboardArrowDown,
                        onClick = { open = true },
                    )
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        folders.forEach { (collection, folderId, folderTitle) ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (collections.size > 1) "${collection.title} · $folderTitle" else folderTitle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                onClick = {
                                    open = false
                                    onFolderClick(collection.id, folderId)
                                },
                            )
                        }
                    }
                }
                // Israeli content gets its own chip when the build has such a folder.
                val israeli = remember(folders) {
                    folders.firstOrNull { (_, _, title) ->
                        title.contains("ישראל") || title.contains("Israel", ignoreCase = true)
                    }
                }
                if (israeli != null) {
                    NetflixChip(
                        text = heEn("ישראלי", "Israeli"),
                        onClick = { onFolderClick(israeli.first.id, israeli.second) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NetflixChip(
    text: String? = null,
    icon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Color.White.copy(alpha = 0.18f) else Color.Transparent)
            .border(1.dp, Color.White.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = if (text == null) 7.dp else 13.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp)) }
        text?.let { Text(it, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
        trailingIcon?.let { Icon(it, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp)) }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Billboard: one big card (swipe for the next), logo, genres, Play + My list; the page behind takes its colour.
// ---------------------------------------------------------------------------------------------------------------

@Composable
internal fun NetflixBillboard(
    items: List<MetaPreview>,
    topSpace: Dp,
    maxCardHeight: Dp = 500.dp,
    playLabel: (MetaPreview) -> String,
    onPlay: (MetaPreview) -> Unit,
    onToggleList: ((MetaPreview) -> Unit)?,
    onOpen: (MetaPreview) -> Unit,
    onActiveArtworkChange: ((String?) -> Unit)? = null,
) {
    if (items.isEmpty()) {
        Spacer(Modifier.height(topSpace))
        return
    }
    val pagerKeys = remember(items) { items.withDuplicateSafeLazyKeys { it.stableKey() }.map { it.lazyKey } }
    val pagerState = rememberPagerState(pageCount = { items.size })
    LaunchedEffect(pagerState, items.size) {
        if (items.size <= 1) return@LaunchedEffect
        while (true) {
            delay(BILLBOARD_ROTATE_MS)
            if (!pagerState.isScrollInProgress) {
                pagerState.animateScrollToPage((pagerState.currentPage + 1) % items.size)
            }
        }
    }
    val current = items[pagerState.currentPage.coerceIn(0, items.lastIndex)]
    val art = current.billboardArt()
    LaunchedEffect(art) { onActiveArtworkChange?.invoke(art) }
    val accent = rememberArtworkDominantColor(art) ?: Color(0xFF202020)
    val animatedAccent by animateColorAsState(accent, tween(500), label = "netflix_billboard_accent")

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(Brush.verticalGradient(listOf(animatedAccent.copy(alpha = 0.85f), NetflixPhoneTokens.page)))
            },
    ) {
        val cardWidth = maxWidth - 32.dp
        // Netflix's phone card is a tall portrait; keep the rows below in view on short phones.
        val cardHeight = (cardWidth * 1.25f).coerceAtMost(maxCardHeight)
        Column {
            Spacer(Modifier.height(topSpace + 8.dp))
            HorizontalPager(
                state = pagerState,
                contentPadding = PaddingValues(horizontal = 16.dp),
                pageSpacing = 12.dp,
                key = { index -> pagerKeys.getOrElse(index) { "billboard#$index" } },
            ) { page ->
                BillboardCard(
                    item = items[page],
                    height = cardHeight,
                    playLabel = playLabel(items[page]),
                    onPlay = { onPlay(items[page]) },
                    onToggleList = onToggleList?.let { { it(items[page]) } },
                    onOpen = { onOpen(items[page]) },
                )
            }
            if (items.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    items.indices.forEach { index ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .size(if (index == pagerState.currentPage) 7.dp else 5.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = if (index == pagerState.currentPage) 0.95f else 0.4f)),
                        )
                    }
                }
            }
        }
    }
}

private fun MetaPreview.billboardArt(): String? =
    poster?.takeIf { it.isNotBlank() } ?: banner?.takeIf { it.isNotBlank() } ?: landscapePoster

@Composable
private fun BillboardCard(
    item: MetaPreview,
    height: Dp,
    playLabel: String,
    onPlay: () -> Unit,
    onToggleList: (() -> Unit)?,
    onOpen: () -> Unit,
) {
    val details = rememberMetaDetails(item)
    val genres = item.genres.ifEmpty { details?.genres.orEmpty() }.take(3)
    val year = (item.releaseInfo ?: details?.releaseInfo)?.let { YEAR.find(it)?.value }
    val tagLine = (genres + listOfNotNull(year)).joinToString("  •  ")
    var logoFailed by remember(item.logo) { mutableStateOf(false) }
    val inList = LocalLibraryMembershipLookup.current.contains(item.id, item.type)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(12.dp))
            .background(NetflixPhoneTokens.placeholder)
            .clickable(onClick = onOpen),
    ) {
        // The portrait poster fits the tall card; titles without one fall back to the wide backdrop.
        AsyncImage(
            model = item.billboardArt(),
            contentDescription = item.name,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.88f))),
        )
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Posters often carry the title already; the clear logo goes on top only when the art is a backdrop.
            val showLogo = item.poster.isNullOrBlank() && !item.logo.isNullOrBlank() && !logoFailed
            if (showLogo) {
                AsyncImage(
                    model = item.logo,
                    contentDescription = item.name,
                    modifier = Modifier.fillMaxWidth(0.62f).aspectRatio(2.6f),
                    contentScale = ContentScale.Fit,
                    onError = { logoFailed = true },
                )
                Spacer(Modifier.height(10.dp))
            } else if (item.poster.isNullOrBlank()) {
                Text(
                    text = item.name,
                    color = NetflixPhoneTokens.textPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
            }
            if (tagLine.isNotBlank()) {
                Text(
                    text = tagLine,
                    color = Color(0xFFE6E6E6),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NetflixButton(
                    text = playLabel,
                    icon = Icons.Rounded.PlayArrow,
                    primary = true,
                    modifier = Modifier.weight(1f),
                    onClick = onPlay,
                )
                if (onToggleList != null) {
                    NetflixButton(
                        text = heEn("הרשימה שלי", "My List"),
                        icon = if (inList) Icons.Rounded.Check else Icons.Rounded.Add,
                        primary = false,
                        modifier = Modifier.weight(1f),
                        onClick = onToggleList,
                    )
                }
            }
        }
    }
}

@Composable
private fun NetflixButton(
    text: String,
    icon: ImageVector,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (primary) Color.White else Color(0xFF505050).copy(alpha = 0.8f))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (primary) Color.Black else Color.White
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun rememberMetaDetails(item: MetaPreview) = run {
    var details by remember(item.type, item.id) { mutableStateOf(MetaDetailsRepository.peek(item.type, item.id)) }
    LaunchedEffect(item.type, item.id) {
        if (details == null) {
            details = runCatching { MetaDetailsRepository.fetch(item.type, item.id) }.getOrNull()
        }
    }
    details
}

// ---------------------------------------------------------------------------------------------------------------
// Rows
// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun NetflixRowHeader(title: String, onViewAllClick: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onViewAllClick != null) Modifier.clickable(onClick = onViewAllClick) else Modifier)
            .padding(start = NetflixPhoneTokens.pageStart, end = NetflixPhoneTokens.pageStart, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = NetflixPhoneTokens.textPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (onViewAllClick != null) {
            Text(
                text = "  " + heEn("הכל ›", "All ›"),
                color = NetflixPhoneTokens.textSecondary,
                fontSize = 13.sp,
            )
        }
    }
}

/** Width of a poster tile: about three and a third posters across a phone, like Netflix. */
@Composable
private fun rememberTileWidth(maxWidth: Dp): Dp =
    remember(maxWidth) {
        ((maxWidth - NetflixPhoneTokens.pageStart - NetflixPhoneTokens.tileGap * 3) / 3.3f).coerceIn(92.dp, 150.dp)
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NetflixPosterRow(
    section: HomeCatalogSection,
    entries: List<MetaPreview>,
    onViewAllClick: (() -> Unit)?,
    onPosterClick: (MetaPreview) -> Unit,
    onPosterLongClick: ((MetaPreview) -> Unit)?,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tileWidth = rememberTileWidth(maxWidth)
        Column {
            NetflixRowHeader(section.title, onViewAllClick)
            LazyRow(
                contentPadding = PaddingValues(horizontal = NetflixPhoneTokens.pageStart),
                horizontalArrangement = Arrangement.spacedBy(NetflixPhoneTokens.tileGap),
            ) {
                // Catalogs can list a title twice: two equal keys in one row crash the app (the shelves use the same guard).
                items(entries.withDuplicateSafeLazyKeys { it.stableKey() }, key = { it.lazyKey }) { keyed ->
                    val item = keyed.value
                    val (width, ratio) = when (item.posterShape) {
                        PosterShape.Poster -> tileWidth to (2f / 3f)
                        PosterShape.Square -> tileWidth * 1.3f to 1f
                        PosterShape.Landscape -> tileWidth * 1.9f to (16f / 9f)
                    }
                    val art = if (item.posterShape == PosterShape.Landscape) {
                        item.landscapePoster ?: item.banner ?: item.poster
                    } else {
                        item.poster
                    }
                    Box(
                        modifier = Modifier
                            .width(width)
                            .aspectRatio(ratio)
                            .clip(RoundedCornerShape(NetflixPhoneTokens.tileCorner))
                            .background(NetflixPhoneTokens.placeholder)
                            .combinedClickable(
                                onClick = { onPosterClick(item) },
                                onLongClick = onPosterLongClick?.let { { it(item) } },
                            ),
                    ) {
                        AsyncImage(
                            model = art,
                            contentDescription = item.name,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                        if (art.isNullOrBlank()) {
                            Text(
                                text = item.name,
                                color = NetflixPhoneTokens.textPrimary,
                                fontSize = 13.sp,
                                modifier = Modifier.align(Alignment.Center).padding(6.dp),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NetflixTop10Row(
    section: HomeCatalogSection,
    entries: List<MetaPreview>,
    onPosterClick: (MetaPreview) -> Unit,
    onPosterLongClick: ((MetaPreview) -> Unit)?,
) {
    val top = entries.take(10)
    val countsDown = section.top10CountsDown()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val posterWidth = rememberTileWidth(maxWidth) * 0.95f
        Column {
            NetflixRowHeader(section.title, null)
            LazyRow(
                contentPadding = PaddingValues(horizontal = NetflixPhoneTokens.pageStart),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(top.withDuplicateSafeLazyKeys { it.stableKey() }, key = { _, it -> it.lazyKey }) { index, keyed ->
                    val item = keyed.value
                    val place = if (countsDown) top.size - index else index + 1
                    Row(
                        modifier = Modifier.combinedClickable(
                            onClick = { onPosterClick(item) },
                            onLongClick = onPosterLongClick?.let { { it(item) } },
                        ),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        BigRankNumber(place, height = posterWidth * 1.5f)
                        AsyncImage(
                            model = item.poster,
                            contentDescription = item.name,
                            modifier = Modifier
                                .offset(x = (-10).dp)
                                .width(posterWidth)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(NetflixPhoneTokens.tileCorner))
                                .background(NetflixPhoneTokens.placeholder),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BigRankNumber(place: Int, height: Dp) {
    val size = (height.value * 0.78f).sp
    Box(contentAlignment = Alignment.BottomCenter) {
        // Black figure with a grey outline, as on Netflix.
        Text(
            text = place.toString(),
            style = TextStyle(fontSize = size, fontWeight = FontWeight.Black, color = NetflixPhoneTokens.page, lineHeight = size),
        )
        Text(
            text = place.toString(),
            style = TextStyle(
                fontSize = size,
                fontWeight = FontWeight.Black,
                color = Color(0xFF9A9A9A),
                lineHeight = size,
                drawStyle = Stroke(width = 5f),
            ),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NetflixContinueWatchingRow(
    title: String,
    items: List<ContinueWatchingItem>,
    onItemClick: ((ContinueWatchingItem) -> Unit)?,
    onItemLongPress: ((ContinueWatchingItem) -> Unit)?,
    onInfoClick: ((ContinueWatchingItem) -> Unit)?,
) {
    if (items.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = rememberTileWidth(maxWidth) * 1.08f
        Column {
            NetflixRowHeader(title, null)
            LazyRow(
                contentPadding = PaddingValues(horizontal = NetflixPhoneTokens.pageStart),
                horizontalArrangement = Arrangement.spacedBy(NetflixPhoneTokens.tileGap),
            ) {
                items(items.withDuplicateSafeLazyKeys { "${it.parentMetaId}:${it.videoId}" }, key = { it.lazyKey }) { keyed ->
                    val item = keyed.value
                    Column(
                        modifier = Modifier
                            .width(width)
                            .clip(RoundedCornerShape(NetflixPhoneTokens.tileCorner))
                            .background(Color(0xFF181818)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.7f)
                                .background(NetflixPhoneTokens.placeholder)
                                .combinedClickable(
                                    onClick = { onItemClick?.invoke(item) },
                                    onLongClick = onItemLongPress?.let { { it(item) } },
                                ),
                        ) {
                            AsyncImage(
                                model = item.poster ?: item.imageUrl ?: item.background,
                                contentDescription = item.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .border(2.dp, Color.White, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0xFF555555))) {
                            Box(
                                Modifier
                                    .fillMaxWidth(item.progressFraction.coerceIn(0f, 1f).takeIf { !item.isNextUp } ?: 0f)
                                    .height(3.dp)
                                    .background(NetflixPhoneTokens.progress),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Info,
                                contentDescription = null,
                                tint = NetflixPhoneTokens.textSecondary,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = onInfoClick != null) { onInfoClick?.invoke(item) }
                                    .padding(6.dp),
                            )
                            Text(
                                text = episodeLabel(item.seasonNumber, item.episodeNumber).orEmpty(),
                                color = NetflixPhoneTokens.textSecondary,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                            Icon(
                                Icons.Rounded.MoreVert,
                                contentDescription = null,
                                tint = NetflixPhoneTokens.textSecondary,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = onItemLongPress != null) { onItemLongPress?.invoke(item) }
                                    .padding(6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Quick sheet on a poster tap: Play right away, My list, watched, full details.
// ---------------------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetflixTitleSheet(
    item: MetaPreview,
    playLabel: String,
    isWatched: Boolean,
    onPlay: () -> Unit,
    onToggleList: (() -> Unit)?,
    onToggleWatched: (() -> Unit)?,
    onDetails: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun closeThen(action: () -> Unit) {
        scope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) }
        action()
    }
    val details = rememberMetaDetails(item)
    val inList = LocalLibraryMembershipLookup.current.contains(item.id, item.type)
    val rating = (item.imdbRating ?: details?.imdbRating)?.takeIf { it.isNotBlank() && it != "0" && it != "0.0" }
    val year = (item.releaseInfo ?: details?.releaseInfo)?.let { YEAR.find(it)?.value }
    val age = (item.ageRating ?: details?.ageRating)?.takeIf { it.isNotBlank() }
    val runtime = (item.runtime ?: details?.runtime)?.takeIf { it.isNotBlank() && !item.type.isSeriesType() }
    val description = (item.description ?: details?.description)?.trim()?.takeIf { it.isNotBlank() }

    NuvioModalBottomSheet(
        onDismissRequest = { scope.launch { dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss) } },
        sheetState = sheetState,
        containerColor = NetflixPhoneTokens.sheet,
        contentColor = NetflixPhoneTokens.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = nuvioSafeBottomPadding(16.dp)),
        ) {
            Row(modifier = Modifier.clickable { closeThen(onDetails) }) {
                AsyncImage(
                    model = item.poster,
                    contentDescription = item.name,
                    modifier = Modifier
                        .width(96.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(NetflixPhoneTokens.tileCorner))
                        .background(NetflixPhoneTokens.placeholder),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.name, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        rating?.let {
                            Text("★ $it", color = NetflixPhoneTokens.rating, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = listOfNotNull(year, age, runtime).joinToString(" · "),
                            color = NetflixPhoneTokens.textSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                    }
                    description?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, fontSize = 13.sp, color = Color(0xFFDDDDDD), maxLines = 4, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            NetflixButton(
                text = playLabel,
                icon = Icons.Rounded.PlayArrow,
                primary = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = { closeThen(onPlay) },
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                if (onToggleList != null) {
                    SheetAction(
                        icon = if (inList) Icons.Rounded.Check else Icons.Rounded.Add,
                        label = heEn("הרשימה שלי", "My List"),
                        onClick = onToggleList,
                    )
                }
                if (onToggleWatched != null) {
                    SheetAction(
                        icon = if (isWatched) Icons.Rounded.CheckCircle else Icons.Rounded.CheckCircleOutline,
                        label = if (isWatched) heEn("נצפה", "Watched") else heEn("סמן כנצפה", "Mark watched"),
                        onClick = onToggleWatched,
                    )
                }
                SheetAction(
                    icon = Icons.Rounded.Info,
                    label = heEn("פרטים ופרקים", "Details"),
                    onClick = { closeThen(onDetails) },
                )
            }
        }
    }
}

@Composable
private fun SheetAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .widthIn(min = 72.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 12.sp, color = Color(0xFFCCCCCC))
    }
}

private const val BILLBOARD_ROTATE_MS = 9_000L
