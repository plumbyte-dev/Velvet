package com.velvet.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velvet.app.ui.components.ArtworkImage
import com.velvet.app.ui.components.ErrorState
import com.velvet.app.ui.components.LoadingState
import com.velvet.app.ui.components.MusicNoteIcon
import com.velvet.app.ui.theme.VelvetTheme
import com.velvet.core.SongItem
import com.velvet.core.highResArtworkUrl

/**
 * Home, editorial layout (not a cover-grid clone):
 * - a full-width gradient hero card for Your mix,
 * - a row of round shortcuts (Discover + artists),
 * - For you as a numbered ranked list with one-tap play,
 * - wide "resume" cards for Jump back in,
 * - wide playlist cards, mood chips, and Explore as a single list card.
 * One owner per song: a song lives in exactly one section on Home.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onPlayItems: (List<SongItem>, Int, String?) -> Unit,
    onNonPlayable: (SongItem) -> Unit,
    onPlayAndOpen: (List<SongItem>, Int, String?) -> Unit = { items, index, label ->
        onPlayItems(items, index, label)
    },
    onOpenMix: (MixCollection) -> Unit = {},
    onOpenCategory: (com.velvet.core.CategoryItem) -> Unit = {},
    onOpenArtist: (SongItem) -> Unit = {},
    onOpenPlaylist: (Long) -> Unit = {},
    onOpenLibrary: () -> Unit = {},
) {
    val state = viewModel.state
    // Swipe down at the top = refresh the whole feed (browse, categories, taste pool).
    PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = { viewModel.load() },
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                            MaterialTheme.colorScheme.background,
                            MaterialTheme.colorScheme.background,
                        ),
                        endY = 520f,
                    )
                )
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(12.dp))

            if (state.loading && state.browseItems.isEmpty() && state.recentEvents.isEmpty()) {
                LoadingState("Loading Velvet...")
                return@Column
            }

            fun playOrNotify(items: List<SongItem>, index: Int, label: String? = null) {
                val item = items.getOrNull(index) ?: return
                if (item.isPlayable) onPlayItems(items, index, label) else onNonPlayable(item)
            }

            fun indexIn(items: List<SongItem>, item: SongItem): Int {
                val byId = items.indexOfFirst { it.id.isNotBlank() && it.id == item.id }
                return if (byId >= 0) byId else items.indexOf(item)
            }

            // One owner per song: For you claims its tracks first, then the smaller
            // shelves get what is left. No song appears twice on Home.
            val seenSongIds = mutableSetOf<String>()
            state.forYouItems.forEach { if (it.id.isNotBlank()) seenSongIds += it.id }
            fun uniqueSongs(items: List<SongItem>): List<SongItem> =
                items.filter { it.id.isBlank() || seenSongIds.add(it.id) }

            val jumpBackItems = uniqueSongs(state.jumpBackItems)
            val exploreItems = uniqueSongs(state.browseItems)

            // 1. Hero card: Your mix, full width, gradient with purple accent.
            val yourMix = state.yourMix
            yourMix?.let { mix ->
                MixHeroCard(mix = mix) { onOpenMix(mix) }
                Spacer(Modifier.height(20.dp))
            }

            // 2. Round shortcuts: Discover (gradient circle) + artists with artwork circles.
            val shortcuts = buildList {
                state.discoverMix?.let { mix ->
                    add(
                        HomeShortcut(
                            label = "Discover",
                            icon = Icons.Rounded.Search,
                            gradient = true,
                            onClick = { onOpenMix(mix) },
                        )
                    )
                }
                state.artistTiles.forEach { artist ->
                    add(
                        HomeShortcut(
                            label = artist.title,
                            artUrl = artist.thumbnailUrl,
                            onClick = { onOpenArtist(artist) },
                        )
                    )
                }
            }
            if (shortcuts.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(end = 8.dp),
                ) {
                    items(shortcuts) { shortcut -> ShortcutCircle(shortcut) }
                }
                Spacer(Modifier.height(24.dp))
            }

            // 3. For you: ranked list, numbered, one-tap play.
            if (state.forYouItems.isNotEmpty()) {
                SectionHeader(
                    title = "For you",
                    subtitle = state.forYouSubtitle,
                    onTrailingClick = { viewModel.refreshForYou() },
                    trailingIcon = Icons.Rounded.Refresh,
                    trailingDescription = "Refresh",
                )
                Spacer(Modifier.height(12.dp))
                SongListCard(
                    items = state.forYouItems.take(FOR_YOU_ON_HOME),
                    showRanks = true,
                    onPlay = { index -> onPlayAndOpen(state.forYouItems, index, "For you") },
                )
                if (state.forYouItems.size > FOR_YOU_ON_HOME && yourMix != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenMix(yourMix) }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Open all ${state.forYouItems.size} tracks in Your mix",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // 4. Jump back in: wide resume cards (art left, title/artist, play chip).
            if (jumpBackItems.isNotEmpty()) {
                SectionHeader("Jump back in", "Pick up where you left off")
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(jumpBackItems) { item ->
                        ResumeCard(item) {
                            playOrNotify(jumpBackItems, indexIn(jumpBackItems, item), "Jump back in")
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // 5. Playlists: wide cards with a 2x2 collage on the left.
            if (state.playlists.isNotEmpty()) {
                SectionHeader(
                    "Playlists",
                    "Your local collections",
                    onTrailingClick = { onOpenLibrary() },
                )
                Spacer(Modifier.height(12.dp))
                val thumbsByPlaylist = state.previewThumbs.groupBy(
                    keySelector = { it.playlistId },
                    valueTransform = { it.thumbnailUrl },
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(state.playlists) { playlist ->
                        PlaylistWideCard(
                            name = playlist.name,
                            songCount = playlist.songCount,
                            thumbs = thumbsByPlaylist[playlist.id].orEmpty().take(4),
                        ) { onOpenPlaylist(playlist.id) }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // 6. Moods: chips.
            val moodKeywords = listOf(
                "happy", "party", "workout", "chill", "relax", "focus", "energ", "romance", "sleep", "commute",
            )
            val moodCategories = moodKeywords.mapNotNull { keyword ->
                state.categories.flatMap { it.items }
                    .firstOrNull { it.title.contains(keyword, ignoreCase = true) }
            }.distinctBy { "${it.browseId}/${it.params}" }.take(8)
            if (moodCategories.isNotEmpty()) {
                SectionHeader("Moods")
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(moodCategories) { category ->
                        MoodChip(
                            label = category.title,
                            dotColor = category.colorArgb?.let { Color(it.toInt()) },
                            onClick = { onOpenCategory(category) },
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // 7. Explore: the home feed as one list card.
            if (state.browseError != null && state.browseItems.isEmpty()) {
                SectionHeader("Explore", "More from the home feed")
                Spacer(Modifier.height(12.dp))
                ErrorState(state.browseError) { viewModel.load() }
            } else if (exploreItems.isNotEmpty()) {
                SectionHeader("Explore", "More from the home feed")
                Spacer(Modifier.height(12.dp))
                SongListCard(
                    items = exploreItems.take(EXPLORE_ON_HOME),
                    showRanks = false,
                    onPlay = { index ->
                        playOrNotify(exploreItems, indexIn(exploreItems, exploreItems[index]), "Explore")
                    },
                )
            }
            Spacer(Modifier.height(96.dp))
        }
    }
}

private const val FOR_YOU_ON_HOME = 6
private const val EXPLORE_ON_HOME = 6

// ---- Building blocks ----------------------------------------------------------

/** Full-width hero card for Your mix: deep ink gradient, one accent play button. */
@Composable
private fun MixHeroCard(mix: MixCollection, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = Modifier.fillMaxWidth().height(140.dp)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                    )
                )
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "MADE FOR YOU",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = mix.title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${mix.items.size} tracks · ${mix.subtitle}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier.size(48.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = "Play ${mix.title}",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

private data class HomeShortcut(
    val label: String,
    val artUrl: String? = null,
    val icon: ImageVector? = null,
    val gradient: Boolean = false,
    val onClick: () -> Unit,
)

/** Round shortcut: artwork or icon in a circle, label below. */
@Composable
private fun ShortcutCircle(shortcut: HomeShortcut) {
    Column(
        modifier = Modifier.width(74.dp).clip(RoundedCornerShape(12.dp))
            .clickable { shortcut.onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(62.dp).clip(CircleShape)
                .background(
                    if (shortcut.gradient) {
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary,
                            )
                        )
                    } else {
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.surfaceContainerHigh,
                                MaterialTheme.colorScheme.surfaceContainerHigh,
                            )
                        )
                    }
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                shortcut.artUrl != null -> AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(highResArtworkUrl(shortcut.artUrl) ?: shortcut.artUrl)
                        .crossfade(true)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                shortcut.icon != null -> Icon(
                    shortcut.icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = shortcut.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Rounded card with a vertical list of songs; optional rank numbers on the left. */
@Composable
private fun SongListCard(
    items: List<SongItem>,
    showRanks: Boolean,
    onPlay: (Int) -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier.fillMaxWidth().clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .padding(vertical = 4.dp),
    ) {
        items.forEachIndexed { index, item ->
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable { onPlay(index) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showRanks) {
                    Text(
                        text = (index + 1).toString().padStart(2, '0'),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(30.dp),
                    )
                }
                ArtworkImage(item.thumbnailUrl, 48.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.displaySubtitle.isNotBlank()) {
                        Text(
                            text = item.displaySubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier.size(32.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = "Play ${item.title}",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (index != items.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                )
            }
        }
    }
}

/** Wide resume card: artwork left, title/artist in the middle, play chip right. */
@Composable
private fun ResumeCard(item: SongItem, width: Dp = 248.dp, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier.width(width).height(72.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .clickable { onClick() }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtworkImage(item.thumbnailUrl, 56.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.displaySubtitle.isNotBlank()) {
                Text(
                    text = item.displaySubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier.size(32.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = "Play ${item.title}",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Wide playlist card: 2x2 collage square on the left, name and count on the right. */
@Composable
private fun PlaylistWideCard(
    name: String,
    songCount: Int,
    thumbs: List<String?>,
    width: Dp = 228.dp,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier.width(width).height(76.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .clickable { onClick() }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(60.dp).clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbs.isEmpty()) {
                Icon(
                    MusicNoteIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            } else if (thumbs.size == 1) {
                PlaylistCollageCell(thumbs[0], Modifier.fillMaxSize())
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    thumbs.chunked(2).take(2).forEach { rowThumbs ->
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            rowThumbs.forEach { url ->
                                PlaylistCollageCell(url, Modifier.weight(1f).fillMaxSize())
                            }
                            if (rowThumbs.size == 1) {
                                Box(
                                    modifier = Modifier.weight(1f).fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (songCount == 1) "1 song" else "$songCount songs",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One collage cell: cropped artwork with a sharp-variant attempt and plain fallback. */
@Composable
private fun PlaylistCollageCell(url: String?, modifier: Modifier = Modifier) {
    if (url.isNullOrBlank()) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
        return
    }
    var displayUrl by remember(url) { mutableStateOf(highResArtworkUrl(url)) }
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(displayUrl).crossfade(true).build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onError = { if (displayUrl != url) displayUrl = url },
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

/** Small rounded mood chip with a category dot. */
@Composable
private fun MoodChip(label: String, dotColor: Color?, onClick: () -> Unit) {
    Row(
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(8.dp).clip(CircleShape)
                .background(dotColor ?: MaterialTheme.colorScheme.primary)
        )
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Bold section header with an optional grey subtitle underneath.
 * [onTrailingClick] adds the action icon - only where a real destination exists.
 */
@Composable
private fun SectionHeader(
    title: String,
    subtitle: String? = null,
    onTrailingClick: (() -> Unit)? = null,
    trailingIcon: ImageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
    trailingDescription: String = "See all",
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
        )
        if (onTrailingClick != null) {
            IconButton(onClick = onTrailingClick) {
                Icon(
                    trailingIcon,
                    contentDescription = trailingDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
    if (subtitle != null) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Split [items] into the minimum number of pages of at most [perPage], spread
 * evenly so the last page is not a lonely single item. 7 tiles / 6 -> [4, 3],
 * 9 songs / 8 -> [5, 4]. Kept for tests and any paged shelf.
 */
internal fun <T> balancedPages(items: List<T>, perPage: Int): List<List<T>> {
    if (items.isEmpty()) return emptyList()
    val pageCount = (items.size + perPage - 1) / perPage
    val base = items.size / pageCount
    val extra = items.size % pageCount
    var index = 0
    return (0 until pageCount).map { page ->
        val size = base + if (page < extra) 1 else 0
        items.subList(index, index + size).also { index += size }
    }
}

// --- Android Studio previews (fake data, no artwork URLs) ---

private fun fakeSong(title: String, artist: String) = SongItem(
    id = title,
    title = title,
    subtitle = artist,
    thumbnailUrl = null,
)

@Preview(showBackground = true, backgroundColor = 0xFF0B0714)
@Composable
private fun HomePreview() {
    VelvetTheme {
        Column(
            modifier = Modifier.background(MaterialTheme.colorScheme.background).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            MixHeroCard(
                mix = MixCollection(
                    title = "Your mix",
                    subtitle = "Ranked from what you play",
                    items = listOf(fakeSong("Trance", "Metro Boomin")),
                )
            ) {}
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ShortcutCircle(HomeShortcut("Discover", icon = Icons.Rounded.Search, gradient = true) {})
                ShortcutCircle(HomeShortcut("Sia") {})
                ShortcutCircle(HomeShortcut("Doja Cat") {})
            }
            SongListCard(
                items = listOf(
                    fakeSong("Paint The Town Red", "Doja Cat"),
                    fakeSong("Agora Hills", "Doja Cat"),
                    fakeSong("Earrings", "Malcolm Todd"),
                ),
                showRanks = true,
                onPlay = {},
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ResumeCard(fakeSong("Trance", "Metro Boomin"), width = 200.dp) {}
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MoodChip("Chill", null) {}
                MoodChip("Party", null) {}
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFFAF8FF)
@Composable
private fun HomeLightPreview() {
    VelvetTheme(darkTheme = false) {
        Column(
            modifier = Modifier.background(MaterialTheme.colorScheme.background).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            MixHeroCard(
                mix = MixCollection(
                    title = "Your mix",
                    subtitle = "Ranked from what you play",
                    items = listOf(fakeSong("Trance", "Metro Boomin")),
                )
            ) {}
            SongListCard(
                items = listOf(fakeSong("Trance", "Metro Boomin")),
                showRanks = true,
                onPlay = {},
            )
        }
    }
}
