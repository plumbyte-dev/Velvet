package com.velvet.app.ui.album

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.FavoriteBorder
import com.velvet.app.ui.components.ShuffleIcon
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.velvet.app.ui.components.CollapsingTopBar
import com.velvet.app.ui.components.EmptyState
import com.velvet.app.ui.components.ErrorState
import com.velvet.app.ui.components.LoadingState
import com.velvet.app.ui.components.SongRow
import com.velvet.app.ui.components.shelfEdgeFade
import com.velvet.core.ArtistRef
import com.velvet.core.SongItem
import com.velvet.core.highResArtworkUrl

/**
 * Album/playlist collection page (A2): full-bleed artwork hero with title/subtitle overlaid,
 * Play + Shuffle actions, the track list, and a "more albums" shelf. Also used for remote
 * playlists from Categories (same browse shape). Z-order/back handled by the parent overlay.
 */
@Composable
fun AlbumScreen(
    container: AppContainer,
    seed: SongItem,
    onBack: () -> Unit,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onPlayShuffled: (List<SongItem>) -> Unit,
    onPlayNext: (SongItem) -> Unit,
    onAddToQueue: (SongItem) -> Unit,
    onAddToPlaylist: (SongItem) -> Unit,
    onOpenArtist: (SongItem) -> Unit,
    onOpenAlbum: (SongItem) -> Unit,
    onShowMessage: (String) -> Unit = {},
) {
    val viewModel = remember(seed.browseId, seed.browseParams) { AlbumViewModel(container, seed) }
    val state = viewModel.state
    val header = state.header ?: seed
    val scrollState = rememberScrollState()
    val collapseAt = with(LocalDensity.current) { 220.dp.roundToPx() }
    val collapsed by remember { derivedStateOf { scrollState.value > collapseAt } }

    Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
            ) {
            // Hero: square collection artwork cropped full-bleed, title overlaid bottom-left.
            val heroUrl = header.thumbnailUrl?.takeIf { it.isNotBlank() }
            val fallbackUrl = highResArtworkUrl(seed.thumbnailUrl)
            var displayUrl by remember(heroUrl, fallbackUrl) { mutableStateOf(heroUrl ?: fallbackUrl) }
            Box(
                modifier = Modifier.fillMaxWidth().height(300.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                if (!displayUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current).data(displayUrl).crossfade(true).build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        onError = { if (displayUrl != fallbackUrl) displayUrl = fallbackUrl },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.45f),
                                Color.Black.copy(alpha = 0.88f),
                            )
                        )
                    )
                )
                // QA-20: top scrim for status icons/back legibility on light artwork.
                Box(
                    modifier = Modifier.fillMaxWidth().height(96.dp).align(Alignment.TopStart)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.5f),
                                    Color.Transparent,
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomStart)
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp),
                ) {
                    Text(
                        text = header.title,
                        style = MaterialTheme.typography.headlineLarge,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val artistRef = header.artistRefs.firstOrNull()
                    val subtitle = header.subtitle.ifBlank { artistRef?.name.orEmpty() }
                    if (subtitle.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        // QA-28: the metadata line is inert text; the artist is a
                        // separate, visibly tappable link below it.
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (artistRef != null && !artistRef.browseId.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        TextButton(
                            onClick = {
                                onOpenArtist(
                                    SongItem(
                                        id = "",
                                        title = artistRef.name,
                                        thumbnailUrl = null,
                                        browseId = artistRef.browseId,
                                    )
                                )
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                horizontal = 0.dp,
                                vertical = 2.dp,
                            ),
                        ) {
                            Text(
                                text = "by ${artistRef.name}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(16.dp))
                when {
                    state.loading -> LoadingState("Loading...")
                    state.error != null -> ErrorState(state.error) { viewModel.load() }
                    state.tracks.isEmpty() -> EmptyState("No playable songs on this page yet.")
                    else -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(onClick = { onPlayItems(state.tracks, 0) }) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Play")
                            }
                            OutlinedButton(
                                onClick = { onPlayShuffled(state.tracks.shuffled()) },
                                enabled = state.tracks.size > 1,
                            ) {
                                Icon(ShuffleIcon, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Shuffle")
                            }
                            Spacer(Modifier.weight(1f))
                            val albumId = header.browseId ?: seed.browseId
                            val albumLiked = albumId != null && albumId in state.likedAlbumIds
                            IconButton(onClick = { viewModel.toggleAlbumLike(header) }) {
                                Icon(
                                    imageVector = if (albumLiked) Icons.Filled.Favorite
                                    else Icons.Outlined.FavoriteBorder,
                                    contentDescription = if (albumLiked) "Remove saved album" else "Save album",
                                    tint = if (albumLiked) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        state.tracks.forEachIndexed { index, track ->
                            SongRow(
                                item = track,
                                onClick = { onPlayItems(state.tracks, index) },
                                onPlayNext = { onPlayNext(track) },
                                onAddToQueue = { onAddToQueue(track) },
                                isLiked = track.id in state.likedIds,
                                onToggleLike = {
                                    val wasLiked = track.id in state.likedIds
                                    viewModel.toggleLike(track)
                                    onShowMessage(
                                        if (wasLiked) "Removed ${track.title} from Liked"
                                        else "Liked ${track.title}"
                                    )
                                },
                                onAddToPlaylist = { onAddToPlaylist(track) },
                            )
                        }
                    }
                }

                if (state.moreAlbums.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    Text("Releases for you", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(12.dp))
                    LazyRow(
                        modifier = Modifier.shelfEdgeFade(MaterialTheme.colorScheme.background),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.moreAlbums) { album ->
                            Column(modifier = Modifier.width(144.dp)) {
                                Box {
                                    ArtworkImage(
                                        album.thumbnailUrl,
                                        144.dp,
                                        Modifier.clip(RoundedCornerShape(16.dp))
                                            .clickable { onOpenAlbum(album) },
                                    )
                                    val saved = album.browseId != null &&
                                        album.browseId in state.likedAlbumIds
                                    IconButton(
                                        onClick = { viewModel.toggleAlbumLike(album) },
                                        modifier = Modifier.align(Alignment.TopEnd)
                                            .padding(4.dp).size(32.dp)
                                            .background(Color.Black.copy(alpha = 0.4f), CircleShape),
                                    ) {
                                        Icon(
                                            imageVector = if (saved) Icons.Filled.Favorite
                                            else Icons.Outlined.FavoriteBorder,
                                            contentDescription = if (saved) "Remove saved album"
                                            else "Save album",
                                            tint = if (saved) MaterialTheme.colorScheme.primary
                                            else Color.White,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Column(Modifier.clickable { onOpenAlbum(album) }) {
                                    Text(
                                        text = album.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(start = 3.dp),
                                    )
                                    val sub = album.subtitle.trim()
                                    if (sub.isNotBlank()) {
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(start = 3.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
                // Clear the floating mini-player above the nav.
                Spacer(Modifier.height(96.dp))
            }
        }
        CollapsingTopBar(
                title = header.title,
                collapsed = collapsed,
                onBack = onBack,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}
