package com.velvet.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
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
 * Home, dense Deezer-style: slidable 2x4 tile pages (artists + actions, every tile
 * opens a page), a compact song list, then one small shelf per remaining intent.
 * One owner per entity: a song lives in exactly one section, an artist in one tile.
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
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            if (state.loading && state.browseItems.isEmpty() && state.recentEvents.isEmpty()) {
                LoadingState("Loading home...")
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

            // 1. Slidable shortcut pages in the reference style: art left, label right.
            val tiles = buildList {
                state.yourMix?.let { mix ->
                    add(
                        HomeTile(
                            label = "Your mix",
                            icon = Icons.Filled.PlayArrow,
                            gradient = true,
                            onClick = { onOpenMix(mix) },
                        )
                    )
                }
                state.discoverMix?.let { mix ->
                    add(
                        HomeTile(
                            label = "Discover",
                            artUrl = mix.items.firstOrNull()?.thumbnailUrl,
                            onClick = { onOpenMix(mix) },
                        )
                    )
                }
                state.artistTiles.forEach { artist ->
                    add(
                        HomeTile(
                            label = artist.title,
                            artUrl = artist.thumbnailUrl,
                            onClick = { onOpenArtist(artist) },
                        )
                    )
                }
            }
            if (tiles.isNotEmpty()) {
                val pages = balancedPages(tiles, TILES_PER_PAGE)
                val pagerState = rememberPagerState(pageCount = { pages.size })
                HorizontalPager(state = pagerState) { page ->
                    TileGrid(pages[page])
                }
                Spacer(Modifier.height(24.dp))
            }

            // 2. For you: the ranked pool as slidable pages of a 4-column song grid.
            if (state.forYouItems.isNotEmpty()) {
                SectionHeader(
                    title = "For you",
                    subtitle = state.forYouSubtitle,
                    onTrailingClick = { viewModel.refreshForYou() },
                    trailingIcon = Icons.Rounded.Refresh,
                    trailingDescription = "Refresh",
                )
                Spacer(Modifier.height(10.dp))
                ForYouPager(state.forYouItems) { index ->
                    onPlayAndOpen(state.forYouItems, index, "For you")
                }
                Spacer(Modifier.height(24.dp))
            }

            // 3. Jump back in: compact cards, songs not already in For you.
            if (jumpBackItems.isNotEmpty()) {
                SectionHeader("Jump back in", "Pick up where you left off")
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(jumpBackItems) { item ->
                        CompactSongCard(item) {
                            playOrNotify(jumpBackItems, indexIn(jumpBackItems, item), "Jump back in")
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // 4. Playlists: compact collage cards.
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
                        PlaylistHomeCard(
                            name = playlist.name,
                            songCount = playlist.songCount,
                            thumbs = thumbsByPlaylist[playlist.id].orEmpty().take(4),
                            width = 128.dp,
                        ) { onOpenPlaylist(playlist.id) }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            // 5. Moods: chips, not giant cards.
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

            // 6. Explore: the YouTube home feed, small and last (server recommends).
            if (state.browseError != null && state.browseItems.isEmpty()) {
                SectionHeader("Explore", "More from the home feed")
                Spacer(Modifier.height(12.dp))
                ErrorState(state.browseError) { viewModel.load() }
            } else if (exploreItems.isNotEmpty()) {
                SectionHeader("Explore", "More from the home feed")
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(exploreItems) { item ->
                        CompactSongCard(item, width = 128.dp) {
                            playOrNotify(exploreItems, indexIn(exploreItems, item), "Explore")
                        }
                    }
                }
            }
            Spacer(Modifier.height(96.dp))
        }
    }
}

// ---- Compact building blocks -------------------------------------------------

/** One tile in a page: artwork or icon, label below. */
private data class HomeTile(
    val label: String,
    val artUrl: String? = null,
    val icon: ImageVector? = null,
    val gradient: Boolean = false,
    val onClick: () -> Unit,
)

/** 2-column grid of wide shortcut cards (3 rows per page in the pager). */
@Composable
private fun TileGrid(tiles: List<HomeTile>, columns: Int = 2) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(columns).forEach { rowTiles ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowTiles.forEach { tile -> HomeTileCard(tile, Modifier.weight(1f)) }
                repeat(columns - rowTiles.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun HomeTileCard(tile: HomeTile, modifier: Modifier = Modifier) {
    val base = if (tile.gradient) {
        Modifier.background(
            Brush.linearGradient(
                listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
            )
        )
    } else {
        Modifier.background(MaterialTheme.colorScheme.surfaceVariant)
    }
    Row(
        modifier = modifier.height(64.dp).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { tile.onClick() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(64.dp).then(base),
            contentAlignment = Alignment.Center,
        ) {
            when {
                tile.artUrl != null -> AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(highResArtworkUrl(tile.artUrl) ?: tile.artUrl)
                        .crossfade(true)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                tile.icon != null -> Icon(
                    tile.icon,
                    contentDescription = null,
                    tint = if (tile.gradient) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = tile.label,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
    }
}

/** Slidable pages of a 4-column song grid (2 rows per page, like the tile grid). */
@Composable
private fun ForYouPager(items: List<SongItem>, onPlay: (Int) -> Unit) {
    val pages = balancedPages(items, SONGS_PER_PAGE)
    val pagerState = rememberPagerState(pageCount = { pages.size })
    HorizontalPager(state = pagerState) { page ->
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            pages[page].chunked(4).forEachIndexed { rowIndex, rowItems ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowItems.forEachIndexed { columnIndex, song ->
                        val index = page * SONGS_PER_PAGE + rowIndex * 4 + columnIndex
                        SongTile(song, Modifier.weight(1f)) { onPlay(index) }
                    }
                    repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Compact song tile: square artwork, one-line title, one-line artist. */
@Composable
private fun SongTile(item: SongItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(10.dp)).clickable { onClick() }) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(highResArtworkUrl(item.thumbnailUrl) ?: item.thumbnailUrl)
                .crossfade(true)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Spacer(Modifier.height(6.dp))
        Column(Modifier.height(32.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.displaySubtitle.ifBlank { " " },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Small vertical card: artwork, one-line title, one-line artist. */
@Composable
private fun CompactSongCard(item: SongItem, width: Dp = 112.dp, onClick: () -> Unit) {
    Column(
        modifier = Modifier.width(width).clip(RoundedCornerShape(12.dp)).clickable { onClick() }
    ) {
        ArtworkImage(item.thumbnailUrl, width)
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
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
}

/** Small rounded mood chip with a category dot. */
@Composable
private fun MoodChip(label: String, dotColor: Color?, onClick: () -> Unit) {
    Row(
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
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
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f),
        )
        if (onTrailingClick != null) {
            IconButton(onClick = onTrailingClick) {
                Icon(
                    trailingIcon,
                    contentDescription = trailingDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
    if (subtitle != null) {
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Local playlist card with a 2x2 artwork collage, name and song count. */
@Composable
private fun PlaylistHomeCard(
    name: String,
    songCount: Int,
    thumbs: List<String?>,
    width: Dp = 168.dp,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.width(width).clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbs.isEmpty()) {
                Icon(
                    MusicNoteIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp),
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
        Spacer(Modifier.height(6.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.titleSmall,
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

private const val TILES_PER_PAGE = 6
private const val SONGS_PER_PAGE = 8

/**
 * Split [items] into the minimum number of pages of at most [perPage], spread
 * evenly so the last page is not a lonely single item (a 2-column grid would
 * otherwise end with one card). 7 tiles / 6 -> [4, 3], 9 songs / 8 -> [5, 4].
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

@Preview(showBackground = true, backgroundColor = 0xFF070D0C)
@Composable
private fun HomeTilesPreview() {
    VelvetTheme {
        Column(
            modifier = Modifier.background(MaterialTheme.colorScheme.background).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            TileGrid(
                listOf(
                    HomeTile("Your mix", icon = Icons.Filled.PlayArrow, gradient = true) {},
                    HomeTile("Discover") {},
                    HomeTile("Sia") {},
                    HomeTile("Doja Cat") {},
                    HomeTile("Tory Lanez") {},
                    HomeTile("Metro Boomin") {},
                )
            )
            Column {
                SectionHeader("For you", "Because you listened to Doja Cat")
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SongTile(fakeSong("Paint The Town Red", "Doja Cat"), Modifier.weight(1f)) {}
                    SongTile(fakeSong("Agora Hills", "Doja Cat"), Modifier.weight(1f)) {}
                    SongTile(fakeSong("Trance", "Metro Boomin"), Modifier.weight(1f)) {}
                    SongTile(fakeSong("Earrings", "Malcolm Todd"), Modifier.weight(1f)) {}
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MoodChip("Chill", null) {}
                MoodChip("Party", null) {}
                MoodChip("Workout", null) {}
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF070D0C)
@Composable
private fun HomeCompactShelfPreview() {
    VelvetTheme {
        Column(
            modifier = Modifier.background(MaterialTheme.colorScheme.background).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column {
                SectionHeader("Jump back in", "Pick up where you left off")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CompactSongCard(fakeSong("Trance", "Metro Boomin")) {}
                    CompactSongCard(fakeSong("Ballad of a Badman", "Tory Lanez")) {}
                }
            }
            Column {
                SectionHeader("Playlists", "Your local collections")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlaylistHomeCard("Late night", 12, listOf(null, null, null), width = 128.dp) {}
                }
            }
        }
    }
}
