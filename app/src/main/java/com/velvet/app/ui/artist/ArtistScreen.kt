package com.velvet.app.ui.artist

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velvet.app.data.AppContainer
import com.velvet.app.ui.components.ArtworkImage
import com.velvet.app.ui.components.BackButton
import com.velvet.app.ui.components.EmptyState
import com.velvet.app.ui.components.ErrorState
import com.velvet.app.ui.components.LoadingState
import com.velvet.app.ui.components.ShuffleIcon
import com.velvet.app.ui.components.SongRow
import com.velvet.app.ui.components.blockTouchesBehind
import com.velvet.core.SongItem
import com.velvet.core.highResArtworkUrl

/**
 * Artist page, Deezer-style: tall hero artwork with the name over it, an action row
 * (heart = follow, share, big shuffle), then latest release, top tracks, albums,
 * singles & EPs, playlists and similar artists. Scrolling collapses the hero into a
 * top bar with back, the artist name and an overflow menu.
 * Only music surfaces are shown (no tours/merch).
 */
@Composable
fun ArtistScreen(
    container: AppContainer,
    seed: SongItem,
    onBack: () -> Unit,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onPlayNext: (SongItem) -> Unit,
    onAddToQueue: (SongItem) -> Unit,
    onOpenArtist: (SongItem) -> Unit,
    onOpenAlbum: (SongItem) -> Unit,
    onOpenPlaylist: (SongItem) -> Unit = {},
    onAddToPlaylist: (SongItem) -> Unit = {},
    onShowMessage: (String) -> Unit = {},
) {
    val viewModel = remember(seed.browseId) { ArtistViewModel(container, seed) }
    val state = viewModel.state
    val hero = state.header ?: seed
    val listState = rememberLazyListState()
    val collapseAt = with(LocalDensity.current) { 300.dp.roundToPx() }
    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > collapseAt
        }
    }
    var menuOpen by remember { mutableStateOf(false) }
    var showAllTracks by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // This overlay sits outside the Scaffold: pin light content colour explicitly.
    Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxSize().blockTouchesBehind(),
    ) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = 96.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item { Hero(hero = hero, seed = seed) }
                item {
                    ActionRow(
                        followed = state.followed,
                        canPlay = state.topSongs.isNotEmpty(),
                        onToggleFollow = { viewModel.toggleFollow() },
                        onShare = {
                            val text = "Listen to ${hero.title} on Velvet"
                            context.startActivity(
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_TEXT, text),
                                    "Share artist",
                                )
                            )
                        },
                        onShuffle = { onPlayItems(state.topSongs.shuffled(), 0) },
                    )
                }

                when {
                    state.loading -> item { LoadingState("Loading artist...") }
                    state.error != null -> item { ErrorState(state.error) { viewModel.load() } }
                    state.isEmpty -> item { EmptyState("Nothing to show for this artist yet.") }
                    else -> {
                        state.albums.firstOrNull()?.let { latest ->
                            item {
                                LatestRelease(
                                    album = latest,
                                    onOpen = { onOpenAlbum(latest) },
                                    onPlay = { onOpenAlbum(latest) },
                                )
                            }
                        }
                        if (state.topSongs.isNotEmpty()) {
                            item {
                                SectionTitle(
                                    title = "Top tracks",
                                    action = when {
                                        state.topSongs.size <= 5 -> null
                                        showAllTracks -> "Show less"
                                        else -> "View all"
                                    },
                                    onAction = { showAllTracks = !showAllTracks },
                                )
                            }
                            val shown = if (showAllTracks) state.topSongs else state.topSongs.take(5)
                            itemsIndexed(shown) { index, song ->
                                Box(Modifier.padding(horizontal = 16.dp)) {
                                    SongRow(
                                        item = song,
                                        onClick = { onPlayItems(shown, index) },
                                        onPlayNext = { onPlayNext(song) },
                                        onAddToQueue = { onAddToQueue(song) },
                                        isLiked = song.id in state.likedIds,
                                        onToggleLike = {
                                            val wasLiked = song.id in state.likedIds
                                            viewModel.toggleLike(song)
                                            onShowMessage(
                                                if (wasLiked) "Removed ${song.title} from Liked"
                                                else "Liked ${song.title}"
                                            )
                                        },
                                        onAddToPlaylist = { onAddToPlaylist(song) },
                                    )
                                }
                            }
                        }
                        if (state.albums.isNotEmpty()) {
                            item { SectionTitle("Albums") }
                            item {
                                MediaRow(
                                    state.albums,
                                    likedAlbumIds = state.likedAlbumIds,
                                    onToggleAlbumLike = { viewModel.toggleAlbumLike(it) },
                                ) { onOpenAlbum(it) }
                            }
                        }
                        if (state.singles.isNotEmpty()) {
                            item { SectionTitle("Singles & EPs") }
                            item {
                                MediaRow(
                                    state.singles,
                                    likedAlbumIds = state.likedAlbumIds,
                                    onToggleAlbumLike = { viewModel.toggleAlbumLike(it) },
                                ) { onOpenAlbum(it) }
                            }
                        }
                        if (state.playlists.isNotEmpty()) {
                            item { SectionTitle("Playlists") }
                            item { MediaRow(state.playlists) { onOpenPlaylist(it) } }
                        }
                        if (state.related.isNotEmpty()) {
                            item { SectionTitle("Similar artists") }
                            item { RelatedRow(state.related) { onOpenArtist(it) } }
                        }
                    }
                }
            }

            // Collapsing top bar: transparent over the hero, solid once scrolled.
            val barColor by animateColorAsState(
                targetValue = if (collapsed) MaterialTheme.colorScheme.surface else Color.Transparent,
                animationSpec = tween(250),
                label = "artistTopBar",
            )
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp)
                    .background(barColor).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackButton(onClick = onBack, onArtwork = !collapsed)
                if (collapsed) {
                    Text(
                        text = hero.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(if (state.followed) "Unfollow artist" else "Follow artist") },
                            onClick = { menuOpen = false; viewModel.toggleFollow() },
                        )
                        if (state.topSongs.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Play top tracks") },
                                onClick = { menuOpen = false; onPlayItems(state.topSongs, 0) },
                            )
                            DropdownMenuItem(
                                text = { Text("Add top tracks to queue") },
                                onClick = {
                                    menuOpen = false
                                    state.topSongs.forEach { onAddToQueue(it) }
                                    onShowMessage("Added ${state.topSongs.size} tracks to queue")
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Tall full-bleed artwork with a scrim, name and audience at the bottom. */
@Composable
private fun Hero(hero: SongItem, seed: SongItem) {
    val heroUrl = hero.thumbnailUrl?.takeIf { it.isNotBlank() }
    val fallbackUrl = highResArtworkUrl(seed.thumbnailUrl)
    var displayUrl by remember(heroUrl, fallbackUrl) { mutableStateOf(heroUrl ?: fallbackUrl) }
    val background = MaterialTheme.colorScheme.background
    Box(modifier = Modifier.fillMaxWidth().height(420.dp)) {
        if (!displayUrl.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(displayUrl).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = { if (displayUrl != fallbackUrl) displayUrl = fallbackUrl },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Spacer(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
        }
        // Fade into the page + top scrim for status icons.
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        Color.Black.copy(alpha = 0.45f),
                        Color.Transparent,
                        background.copy(alpha = 0.75f),
                        background,
                    )
                )
            )
        )
        Column(
            modifier = Modifier.align(Alignment.BottomStart)
                .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
        ) {
            Text(
                text = hero.title,
                style = MaterialTheme.typography.headlineLarge,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val audience = hero.subtitle.ifBlank { seed.displaySubtitle }
            if (audience.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = audience,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Heart (follow) · share · big shuffle, directly under the hero (Deezer layout). */
@Composable
private fun ActionRow(
    followed: Boolean,
    canPlay: Boolean,
    onToggleFollow: () -> Unit,
    onShare: () -> Unit,
    onShuffle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        IconButton(onClick = onToggleFollow) {
            Icon(
                imageVector = if (followed) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = if (followed) "Unfollow" else "Follow",
                tint = if (followed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        IconButton(onClick = onShare) {
            Icon(Icons.Filled.Share, contentDescription = "Share", tint = MaterialTheme.colorScheme.onSurface)
        }
        Spacer(Modifier.weight(1f))
        if (canPlay) {
            Box(
                modifier = Modifier.size(56.dp).clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
                        )
                    )
                    .clickable { onShuffle() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    ShuffleIcon,
                    contentDescription = "Shuffle top tracks",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/** Wide "latest release" banner: artwork, name, artist, play. */
@Composable
private fun LatestRelease(album: SongItem, onOpen: () -> Unit, onPlay: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Text("Latest release", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { onOpen() }
                .padding(10.dp),
        ) {
            ArtworkImage(album.thumbnailUrl, 64.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = album.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = album.subtitle.trim()
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onPlay) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Play release", tint = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** Section heading with an optional text action ("View all"). */
@Composable
private fun SectionTitle(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

/** Horizontal square cards (albums, singles, playlists), with an optional heart overlay. */
@Composable
private fun MediaRow(
    items: List<SongItem>,
    likedAlbumIds: Set<String> = emptySet(),
    onToggleAlbumLike: ((SongItem) -> Unit)? = null,
    onClick: (SongItem) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
    ) {
        items(items) { item ->
            Column(
                modifier = Modifier.width(144.dp).clip(RoundedCornerShape(16.dp)).clickable { onClick(item) },
            ) {
                Box {
                    ArtworkImage(item.thumbnailUrl, 144.dp)
                    if (onToggleAlbumLike != null) {
                        val saved = item.browseId != null && item.browseId in likedAlbumIds
                        IconButton(
                            onClick = { onToggleAlbumLike(item) },
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(32.dp)
                                .background(Color.Black.copy(alpha = 0.4f), CircleShape),
                        ) {
                            Icon(
                                imageVector = if (saved) Icons.Filled.Favorite
                                else Icons.Outlined.FavoriteBorder,
                                contentDescription = if (saved) "Remove saved album" else "Save album",
                                tint = if (saved) MaterialTheme.colorScheme.primary else Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 3.dp),
                )
                val sub = item.subtitle.trim()
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 3.dp, end = 3.dp),
                    )
                }
            }
        }
    }
}

/** Similar artists as circular avatars with one metric line. */
@Composable
private fun RelatedRow(items: List<SongItem>, onClick: (SongItem) -> Unit) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
    ) {
        items(items) { artist ->
            Column(
                modifier = Modifier.width(112.dp).clickable { onClick(artist) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier.size(104.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    val url = artist.thumbnailUrl
                    var artUrl by remember(url) { mutableStateOf(highResArtworkUrl(url)) }
                    if (!url.isNullOrBlank()) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(artUrl).crossfade(true).build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            onError = { if (artUrl != url) artUrl = url },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = artist.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // One metric only: monthly audience when present (never mix units).
                val segments = artist.subtitle.split('•').map { it.trim() }
                val sub = segments.firstOrNull { it.contains("monthly audience", ignoreCase = true) }
                    ?: if (segments.any { it.contains("subscribers", ignoreCase = true) }) {
                        ""
                    } else {
                        artist.displaySubtitle.ifBlank { artist.subtitle }
                    }
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
