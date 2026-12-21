package com.velvet.app.ui.home

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velvet.app.ui.components.CollapsingTopBar
import com.velvet.app.ui.components.MusicNoteIcon
import com.velvet.app.ui.components.ShuffleIcon
import com.velvet.app.ui.components.SongRow
import com.velvet.core.SongItem
import com.velvet.core.highResArtworkUrl

/**
 * A locally assembled mix (Your mix, Discover) opened like a playlist/album:
 * full-bleed collage hero with the title overlaid, Play/Shuffle, then the same
 * SongRow track list as the album page.
 */
@Composable
fun MixDetailScreen(
    collection: MixCollection,
    onBack: () -> Unit,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onPlayShuffled: (List<SongItem>) -> Unit,
    onPlayNext: (SongItem) -> Unit = {},
    onAddToQueue: (SongItem) -> Unit = {},
    onAddToPlaylist: (SongItem) -> Unit = {},
    likedIds: Set<String> = emptySet(),
    onToggleLike: (SongItem) -> Unit = {},
) {
    val listState = rememberLazyListState()
    val collapseAt = with(LocalDensity.current) { 220.dp.roundToPx() }
    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > collapseAt
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 96.dp),
            ) {
                item { MixHero(collection) }
            item {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { onPlayItems(collection.items, 0) }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Play")
                        }
                        OutlinedButton(
                            onClick = { onPlayShuffled(collection.items.shuffled()) },
                            enabled = collection.items.size > 1,
                        ) {
                            Icon(ShuffleIcon, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Shuffle")
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
            itemsIndexed(collection.items, key = { index, song -> "$index-${song.id}" }) { index, song ->
                Box(Modifier.padding(horizontal = 16.dp)) {
                    SongRow(
                        item = song,
                        onClick = { onPlayItems(collection.items, index) },
                        onPlayNext = { onPlayNext(song) },
                        onAddToQueue = { onAddToQueue(song) },
                        isLiked = song.id in likedIds,
                        onToggleLike = { onToggleLike(song) },
                        onAddToPlaylist = { onAddToPlaylist(song) },
                    )
                }
            }
            }
            CollapsingTopBar(
                title = collection.title,
                collapsed = collapsed,
                onBack = onBack,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}

/** Full-bleed collage hero, scrim and the title/count overlaid at the bottom (top bar is an overlay). */
@Composable
private fun MixHero(collection: MixCollection) {
    Box(
        modifier = Modifier.fillMaxWidth().height(300.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val covers = collection.coverUrls.take(4)
        when {
            covers.isEmpty() -> Icon(
                MusicNoteIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center).size(56.dp),
            )
            covers.size == 1 -> MixCoverArt(covers[0], Modifier.fillMaxSize())
            else -> Column(modifier = Modifier.fillMaxSize()) {
                covers.chunked(2).take(2).forEach { rowCovers ->
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        rowCovers.forEach { url -> MixCoverArt(url, Modifier.weight(1f).fillMaxSize()) }
                        if (rowCovers.size == 1) {
                            Box(
                                modifier = Modifier.weight(1f).fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            )
                        }
                    }
                }
            }
        }
        // Fade into the page and keep the overlaid text legible.
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        Color.Black.copy(alpha = 0.35f),
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.45f),
                        Color.Black.copy(alpha = 0.88f),
                    )
                )
            )
        )
        Column(
            modifier = Modifier.align(Alignment.BottomStart)
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        ) {
            Text(
                text = collection.title,
                style = MaterialTheme.typography.headlineLarge,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = (if (collection.items.size == 1) "1 song" else "${collection.items.size} songs") +
                    " · " + collection.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One collage cell with sharp-variant attempt and plain fallback. */
@Composable
private fun MixCoverArt(url: String?, modifier: Modifier = Modifier) {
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
