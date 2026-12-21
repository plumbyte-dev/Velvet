package com.velvet.app.ui.library

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.velvet.app.ui.components.ArtworkImage
import com.velvet.app.ui.components.BackButton
import com.velvet.app.ui.components.DownloadIcon
import com.velvet.app.ui.components.EmptyState
import com.velvet.app.ui.components.ShuffleIcon
import com.velvet.app.ui.components.SongRow
import com.velvet.app.ui.components.blockTouchesBehind
import com.velvet.core.SongItem

/** Library destinations that open as their own page (like the artist/album pages). */
enum class LibraryPage(val title: String) {
    MAIN(""),
    FAVORITES("Favorite tracks"),
    DOWNLOADS("Downloaded music"),
    HISTORY("Listening history"),
    PLAYLISTS("Playlists"),
}

/**
 * A Library sub-page: its own top bar (back, title, search or +) and content,
 * rendered over the Library tab so the bottom nav stays visible.
 */
@Composable
fun LibraryDetailPage(
    page: LibraryPage,
    viewModel: LibraryViewModel,
    onBack: () -> Unit,
    onGoSearch: () -> Unit,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onPlayNext: (SongItem) -> Unit,
    onAddToQueue: (SongItem) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onAddToPlaylist: (SongItem) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val state = viewModel.state
    var showCreate by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxSize().blockTouchesBehind(),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackButton(onClick = onBack)
                Text(
                    text = page.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                if (page == LibraryPage.PLAYLISTS) {
                    IconButton(onClick = { showCreate = true }) {
                        Icon(Icons.Filled.Add, contentDescription = "New playlist")
                    }
                }
            }
            when (page) {
                LibraryPage.FAVORITES -> FavoritesPage(
                    state = state,
                    onGoSearch = onGoSearch,
                    onPlayItems = onPlayItems,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    onAddToPlaylist = onAddToPlaylist,
                    onToggleLike = { viewModel.toggleLike(it) },
                    onShowMessage = onShowMessage,
                )
                LibraryPage.DOWNLOADS -> DownloadsPage(
                    state = state,
                    onGoSearch = onGoSearch,
                    onPlayItems = onPlayItems,
                    onRemove = { viewModel.removeDownload(it) },
                )
                LibraryPage.HISTORY -> HistoryPage(
                    state = state,
                    onGoSearch = onGoSearch,
                    onPlayItems = onPlayItems,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    onAddToPlaylist = onAddToPlaylist,
                    onToggleLike = { viewModel.toggleLike(it) },
                    onShowMessage = onShowMessage,
                )
                LibraryPage.PLAYLISTS -> PlaylistsPage(
                    state = state,
                    onOpenPlaylist = onOpenPlaylist,
                )
                LibraryPage.MAIN -> Unit
            }
        }
    }

    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = viewModel::createPlaylist,
        )
    }
}

/** Liked songs as their own page: mosaic cover, title, play/shuffle and the list. */
@Composable
private fun FavoritesPage(
    state: LibraryUiState,
    onGoSearch: () -> Unit,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onPlayNext: (SongItem) -> Unit,
    onAddToQueue: (SongItem) -> Unit,
    onAddToPlaylist: (SongItem) -> Unit,
    onToggleLike: (SongItem) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val items = state.likedItems
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 120.dp),
    ) {
        item {
            CoverMosaic(
                thumbs = items.take(4).map { it.thumbnailUrl },
                fallback = Icons.Filled.Favorite,
            )
            Spacer(Modifier.height(16.dp))
            Text("Favorite tracks", style = MaterialTheme.typography.headlineLarge)
            Text(
                text = "By you · " + if (items.size == 1) "1 track" else "${items.size} tracks",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 3.dp),
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { onPlayItems(items, 0) }, enabled = items.isNotEmpty()) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Play")
                }
                OutlinedButton(
                    onClick = { onPlayItems(items.shuffled(), 0) },
                    enabled = items.size > 1,
                ) {
                    Icon(ShuffleIcon, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Shuffle")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (items.isEmpty()) {
            item {
                EmptyState(
                    message = "Songs you like will appear here.\nTap the heart on a song to add it.",
                    actionLabel = "Search for music",
                    onAction = onGoSearch,
                )
            }
        } else {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                SongRow(
                    item = item,
                    onClick = { onPlayItems(items, index) },
                    onPlayNext = { onPlayNext(item) },
                    onAddToQueue = { onAddToQueue(item) },
                    isLiked = true,
                    onToggleLike = {
                        onToggleLike(item)
                        onShowMessage("Removed ${item.title} from Liked")
                    },
                    onAddToPlaylist = { onAddToPlaylist(item) },
                )
            }
        }
    }
}

/** 4:3 mosaic cover for a collection page (heart when there is no artwork yet). */
@Composable
private fun CoverMosaic(thumbs: List<String?>, fallback: ImageVector) {
    Box(
        modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbs.isEmpty()) {
            Icon(
                imageVector = fallback,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(72.dp),
            )
        } else if (thumbs.size == 1) {
            CollageCell(thumbs[0], Modifier.fillMaxSize())
        } else {
            Column(Modifier.fillMaxSize()) {
                thumbs.chunked(2).take(2).forEach { rowThumbs ->
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        rowThumbs.forEach { url -> CollageCell(url, Modifier.weight(1f).fillMaxSize()) }
                        if (rowThumbs.size == 1) {
                            Box(
                                Modifier.weight(1f).fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Downloaded songs as their own page: offline empty state, or the list with sizes. */
@Composable
private fun DownloadsPage(
    state: LibraryUiState,
    onGoSearch: () -> Unit,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onRemove: (String) -> Unit,
) {
    if (state.downloads.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 120.dp),
            ) {
                Box(
                    modifier = Modifier.size(64.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        DownloadIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text("Download music", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Downloaded songs play offline. Open a song in the player and tap Download.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onGoSearch) { Text("Find music") }
            }
        }
    } else {
        val items = state.downloadItems
        Column(Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                Text(
                    text = (if (items.size == 1) "1 song" else "${items.size} songs") +
                        " · ${formatBytes(state.downloads.sumOf { it.bytes })}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onPlayItems(items, 0) }) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Play all")
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 120.dp),
            ) {
                itemsIndexed(state.downloads, key = { _, row -> row.songId }) { index, row ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onPlayItems(items, index) }
                            .padding(vertical = 6.dp),
                    ) {
                        ArtworkImage(row.thumbnailUrl, 48.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = row.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = row.artistName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { onRemove(row.songId) }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Remove download",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Listening history as its own page, newest first. */
@Composable
private fun HistoryPage(
    state: LibraryUiState,
    onGoSearch: () -> Unit,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onPlayNext: (SongItem) -> Unit,
    onAddToQueue: (SongItem) -> Unit,
    onAddToPlaylist: (SongItem) -> Unit,
    onToggleLike: (SongItem) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val items = state.historyItems
    if (items.isEmpty()) {
        EmptyState(
            message = "No history yet.\nSongs you play will show up here.",
            actionLabel = "Search for music",
            onAction = onGoSearch,
        )
    } else {
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 120.dp),
        ) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                SongRow(
                    item = item,
                    onClick = { onPlayItems(items, index) },
                    onPlayNext = { onPlayNext(item) },
                    onAddToQueue = { onAddToQueue(item) },
                    isLiked = item.id in state.likedIds,
                    onToggleLike = {
                        val wasLiked = item.id in state.likedIds
                        onToggleLike(item)
                        onShowMessage(
                            if (wasLiked) "Removed ${item.title} from Liked"
                            else "Liked ${item.title}"
                        )
                    },
                    onAddToPlaylist = { onAddToPlaylist(item) },
                )
            }
        }
    }
}

/** All local playlists as a grid (the Library row's chevron destination). */
@Composable
private fun PlaylistsPage(state: LibraryUiState, onOpenPlaylist: (Long) -> Unit) {
    if (state.playlists.isEmpty()) {
        EmptyState(message = "No playlists yet.\nCreate one with + or import one from another service.")
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 120.dp),
        ) {
            items(state.playlists, key = { it.id }) { playlist ->
                PlaylistCard(
                    name = playlist.name,
                    songCount = playlist.songCount,
                    thumbs = state.previewThumbs
                        .filter { it.playlistId == playlist.id }
                        .take(4).map { it.thumbnailUrl },
                    onClick = { onOpenPlaylist(playlist.id) },
                )
            }
        }
    }
}

/** New-playlist dialog, shared by the Library page and its Playlists sub-page. */
@Composable
internal fun CreatePlaylistDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New playlist") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Playlist name") },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onCreate(name)
                    onDismiss()
                },
                enabled = name.isNotBlank(),
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
