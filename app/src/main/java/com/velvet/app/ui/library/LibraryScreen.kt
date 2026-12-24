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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velvet.app.ui.components.ArtworkImage
import com.velvet.app.ui.components.DownloadIcon
import com.velvet.app.ui.components.LoadingState
import com.velvet.app.ui.components.MusicNoteIcon
import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.highResArtworkUrl

/**
 * Library, Deezer-style: one scrollable page - favorite tracks card, playlists
 * (horizontal cards), import from other services, downloads and listening history.
 * The card/rows open their own pages ([LibraryPage]) like the artist/album pages;
 * this screen only keeps the overview.
 */
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onGoSearch: () -> Unit,
    onOpenPage: (LibraryPage) -> Unit = {},
    onOpenPlaylist: (Long) -> Unit = {},
    onOpenAlbum: (SongItem) -> Unit = {},
    onOpenArtist: (SongItem) -> Unit = {},
    onShowMessage: (String) -> Unit = {},
) {
    val state = viewModel.state
    var showCreate by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    // A finished import closes the dialog and opens the new playlist - that IS the
    // confirmation - plus a short floater with the match count.
    LaunchedEffect(viewModel.importPhase) {
        val done = viewModel.importPhase as? ImportPhase.Done ?: return@LaunchedEffect
        showImport = false
        focusManager.clearFocus()
        keyboardController?.hide()
        onOpenPlaylist(done.playlistId)
        onShowMessage(
            buildString {
                append("Imported \"${done.playlistName}\" - ")
                append("${done.matched} of ${done.total} tracks")
                if (done.truncated) append(" (first 100)")
            }
        )
        viewModel.dismissImport()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // Bottom room for the floating mini-player above the nav.
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 120.dp),
    ) {
        if (!state.loaded) {
            item { LoadingState("Loading library...") }
        }

        // Favorite tracks: the liked songs, Deezer-style card with a play action.
        item {
            FavoriteTracksCard(
                count = state.likedItems.size,
                onOpen = { onOpenPage(LibraryPage.FAVORITES) },
                onPlay = { if (state.likedItems.isNotEmpty()) onPlayItems(state.likedItems, 0) },
            )
        }

        // Playlists: horizontal collage cards, chevron opens the full grid page.
        item {
            SectionRow(
                title = "Playlists",
                count = state.playlists.size,
                onOpen = { onOpenPage(LibraryPage.PLAYLISTS) },
            )
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    CreatePlaylistTile { showCreate = true }
                }
                items(state.playlists, key = { it.id }) { playlist ->
                    PlaylistCard(
                        name = playlist.name,
                        songCount = playlist.songCount,
                        thumbs = state.previewThumbs
                            .filter { it.playlistId == playlist.id }
                            .take(4).map { it.thumbnailUrl },
                        modifier = Modifier.width(128.dp),
                        onClick = { onOpenPlaylist(playlist.id) },
                    )
                }
            }
        }

        // Saved albums: hearted from the artist/album pages, kept locally.
        if (state.likedAlbums.isNotEmpty()) {
            item {
                Text(
                    text = "Saved albums",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(state.likedAlbums, key = { it.browseId }) { album ->
                        Column(
                            modifier = Modifier.width(128.dp).clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onOpenAlbum(
                                        SongItem(
                                            id = "",
                                            title = album.title,
                                            subtitle = album.artistName.orEmpty(),
                                            thumbnailUrl = album.thumbnailUrl,
                                            browseId = album.browseId,
                                            kind = ItemKind.ALBUM,
                                        )
                                    )
                                },
                        ) {
                            ArtworkImage(album.thumbnailUrl, 128.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = album.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!album.artistName.isNullOrBlank()) {
                                Text(
                                    text = album.artistName,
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
        }

        // Followed artists: circular avatars, tap opens the artist page.
        if (state.followedArtists.isNotEmpty()) {
            item {
                Text(
                    text = "Artists you follow",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(state.followedArtists, key = { it.browseId ?: it.title }) { artist ->
                        Column(
                            modifier = Modifier.width(96.dp).clickable { onOpenArtist(artist) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier.size(96.dp).clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center,
                            ) {
                                val url = artist.thumbnailUrl
                                if (!url.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(LocalContext.current)
                                            .data(highResArtworkUrl(url) ?: url).crossfade(true).build(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        MusicNoteIcon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(36.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = artist.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }

        // Import from another service by playlist link.
        item {
            LibraryActionRow(
                icon = Icons.Filled.Add,
                title = "Import playlist",
                subtitle = "From Spotify, Deezer, YouTube Music or Velvet",
                onClick = { showImport = true },
            )
        }

        // Downloads page.
        item {
            LibraryActionRow(
                icon = DownloadIcon,
                title = "Download music",
                subtitle = if (state.downloads.isEmpty()) "Nothing downloaded yet" else {
                    val items = state.downloads
                    (if (items.size == 1) "1 song" else "${items.size} songs") +
                        " · ${formatBytes(items.sumOf { it.bytes })}"
                },
                chevron = true,
                onClick = { onOpenPage(LibraryPage.DOWNLOADS) },
            )
        }

        // Listening history page.
        item {
            LibraryActionRow(
                icon = Icons.Filled.DateRange,
                title = "Listening history",
                subtitle = if (state.historyItems.isEmpty()) "Nothing played yet" else {
                    val count = state.historyItems.size
                    if (count == 1) "1 song" else "$count songs"
                },
                chevron = true,
                onClick = { onOpenPage(LibraryPage.HISTORY) },
            )
        }
    }

    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = viewModel::createPlaylist,
        )
    }

    if (showImport) {
        ImportDialog(
            viewModel = viewModel,
            onDismiss = {
                showImport = false
                viewModel.dismissImport()
            },
        )
    }
}

/** Deezer-style favorite tracks card: heart tile, count and a round play button. */
@Composable
private fun FavoriteTracksCard(
    count: Int,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { onOpen() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(
                Brush.linearGradient(
                    listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
                )
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Favorite,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Favorite tracks", style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (count == 1) "1 track" else "$count tracks",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(
            modifier = Modifier.size(44.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(enabled = count > 0) { onPlay() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = "Play favorite tracks",
                tint = if (count > 0) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Section heading with a count and a chevron into its page (Playlists). */
@Composable
private fun SectionRow(
    title: String,
    count: Int,
    onOpen: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
    ) {
        Icon(
            Icons.Filled.Favorite,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        Text(
            text = "$count",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = onOpen, modifier = Modifier.size(32.dp)) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open playlists",
            )
        }
    }
}

/** One rounded utility row (import, downloads, history) with an icon tile. */
@Composable
private fun LibraryActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    chevron: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
    ) {
        Box(
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (chevron) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** First tile of the playlists row: a "+" tile like Deezer's Create playlist. */
@Composable
private fun CreatePlaylistTile(onClick: () -> Unit) {
    Column(
        modifier = Modifier.width(128.dp).clip(RoundedCornerShape(16.dp)).clickable { onClick() },
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Add,
                contentDescription = "Create playlist",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Create playlist",
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 3.dp),
        )
    }
}

/** Local playlist card with a 2x2 artwork collage (Deezer-style), name and track count. */
@Composable
internal fun PlaylistCard(
    name: String,
    songCount: Int,
    thumbs: List<String?>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(modifier = modifier.clip(RoundedCornerShape(16.dp)).clickable { onClick() }) {
        Box(
            modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbs.isEmpty()) {
                Icon(
                    MusicNoteIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(44.dp),
                )
            } else if (thumbs.size == 1) {
                CollageCell(thumbs[0], Modifier.fillMaxSize())
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    thumbs.chunked(2).take(2).forEach { rowThumbs ->
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            rowThumbs.forEach { url ->
                                CollageCell(url, Modifier.weight(1f).fillMaxSize())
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
        Spacer(Modifier.height(8.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 3.dp),
        )
        Text(
            text = if (songCount == 1) "1 track · By you" else "$songCount tracks · By you",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 3.dp),
        )
    }
}

/** One collage cell: cropped artwork with a sharp-variant attempt and plain fallback. */
@Composable
internal fun CollageCell(url: String?, modifier: Modifier = Modifier) {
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

/** Import-from-link dialog: link field, live progress and the result summary. */
@Composable
private fun ImportDialog(viewModel: LibraryViewModel, onDismiss: () -> Unit) {
    var link by remember { mutableStateOf("") }
    val phase = viewModel.importPhase
    val running = phase is ImportPhase.Reading || phase is ImportPhase.Matching

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Import playlist") },
        text = {
            Column {
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it },
                    label = { Text("Playlist link") },
                    placeholder = { Text("https://open.spotify.com/playlist/...") },
                    singleLine = true,
                    enabled = !running,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Paste a public playlist link from Spotify, Deezer or YouTube Music, or a Velvet playlist link from another phone. Other links are matched on YouTube Music; Velvet links keep every song and artist exactly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when (phase) {
                    ImportPhase.Reading -> {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Reading playlist...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    is ImportPhase.Matching -> {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { phase.done.toFloat() / phase.total.coerceAtLeast(1) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Matching ${phase.done} of ${phase.total} tracks on YouTube Music...",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    is ImportPhase.Done -> {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = buildString {
                                append("Imported \"${phase.playlistName}\" - ")
                                append("${phase.matched} of ${phase.total} tracks matched.")
                                if (phase.truncated) append(" Large playlists are capped at the first 100 tracks.")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    is ImportPhase.Failed -> {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = phase.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    ImportPhase.Idle -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { viewModel.importPlaylist(link) },
                enabled = link.isNotBlank() && !running && phase !is ImportPhase.Done,
            ) { Text("Import") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (running) "Cancel" else "Close") }
        },
    )
}

/** Human-readable byte size for the downloads row ("18 MB"). */
internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    else -> "${bytes / 1024} KB"
}
