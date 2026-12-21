package com.velvet.app.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velvet.app.data.AppContainer
import com.velvet.app.data.MostPlayedRow
import com.velvet.app.data.PlayEventEntity
import com.velvet.app.data.PlaylistImporter
import com.velvet.app.data.PlaylistPreviewThumb
import com.velvet.app.data.PlaylistWithCount
import com.velvet.app.data.toSongItem
import com.velvet.app.ui.home.toSongItem
import com.velvet.core.SongItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class LibraryUiState(
    val mostPlayed: List<MostPlayedRow> = emptyList(),
    val recentEvents: List<PlayEventEntity> = emptyList(),
    val playlists: List<PlaylistWithCount> = emptyList(),
    val previewThumbs: List<PlaylistPreviewThumb> = emptyList(),
    val likedIds: Set<String> = emptySet(),
    /** Liked songs as playable items (QA-09: backed by the existing likedSongs Flow). */
    val likedItems: List<SongItem> = emptyList(),
    /** Saved (hearted) albums, newest first. */
    val likedAlbums: List<com.velvet.app.data.LikedAlbumEntity> = emptyList(),
    /** Artists you follow, for the Library artist row. */
    val followedArtists: List<SongItem> = emptyList(),
    /**: downloaded songs (Downloads tab) and their ids (player button state). */
    val downloads: List<com.velvet.app.data.DownloadedSongRow> = emptyList(),
    val downloadedIds: Set<String> = emptySet(),
    val loaded: Boolean = false,
) {
    val mostPlayedItems: List<SongItem>
        get() = mostPlayed.map { row ->
            SongItem(id = row.songId, title = row.title, subtitle = row.subtitle, thumbnailUrl = row.thumbnailUrl)
        }

    /** History: one row per song, most recently played first. */
    val historyItems: List<SongItem>
        get() = recentEvents
            .distinctBy { it.songId }
            .map { it.toSongItem() }

    /** Downloads as playable items. */
    val downloadItems: List<SongItem>
        get() = downloads.map { row ->
            SongItem(
                id = row.songId,
                title = row.title,
                subtitle = row.artistName,
                thumbnailUrl = row.thumbnailUrl,
                durationMs = row.durationMs,
            )
        }
}

/** Progress of a playlist import (link -> external tracks -> YouTube Music matches). */
sealed interface ImportPhase {
    data object Idle : ImportPhase
    data object Reading : ImportPhase
    data class Matching(val done: Int, val total: Int) : ImportPhase
    data class Done(
        val playlistId: Long,
        val playlistName: String,
        val matched: Int,
        val total: Int,
        val truncated: Boolean,
    ) : ImportPhase

    data class Failed(val message: String) : ImportPhase
}

/** Library state from Room flows: history, playlists + likes, downloads  and playlist import. */
class LibraryViewModel(private val container: AppContainer) : ViewModel() {
    var state by mutableStateOf(LibraryUiState())
        private set

    var importPhase by mutableStateOf<ImportPhase>(ImportPhase.Idle)
        private set
    private var importJob: Job? = null

    init {
        viewModelScope.launch {
            container.playEventDao.mostPlayed(100)
                .catch { state = state.copy(loaded = true) }
                .collect { rows -> state = state.copy(mostPlayed = rows, loaded = true) }
        }
        viewModelScope.launch {
            container.playEventDao.recentEvents(200)
                .catch { state = state.copy(loaded = true) }
                .collect { events -> state = state.copy(recentEvents = events, loaded = true) }
        }
        viewModelScope.launch {
            container.libraryRepository.playlists
                .catch { }
                .collect { state = state.copy(playlists = it) }
        }
        viewModelScope.launch {
            container.libraryRepository.playlistPreviews
                .catch { }
                .collect { state = state.copy(previewThumbs = it) }
        }
        viewModelScope.launch {
            container.libraryRepository.likedIds
                .catch { }
                .collect { state = state.copy(likedIds = it.toSet()) }
        }
        viewModelScope.launch {
            container.libraryRepository.likedSongs
                .catch { }
                .collect { songs -> state = state.copy(likedItems = songs.map { it.toSongItem() }) }
        }
        viewModelScope.launch {
            container.libraryRepository.likedAlbums
                .catch { }
                .collect { albums -> state = state.copy(likedAlbums = albums) }
        }
        viewModelScope.launch {
            // Follows store browseIds only: resolve display names/artwork from the
            // local artists catalogue (kept fresh whenever an artist page is opened).
            val artists = runCatching { container.artistDao.all() }.getOrDefault(emptyList())
            container.libraryRepository.followedIds.catch { }.collect { ids ->
                val followed = ids.toSet()
                state = state.copy(
                    followedArtists = artists
                        .filter { it.browseId in followed }
                        .map {
                            SongItem(
                                id = "",
                                title = it.name,
                                thumbnailUrl = it.thumbnailUrl,
                                browseId = it.browseId,
                                kind = com.velvet.core.ItemKind.ARTIST,
                            )
                        }
                )
            }
        }
        viewModelScope.launch {
            container.database.downloadDao().observeAll()
                .catch { }
                .collect { rows ->
                    state = state.copy(downloads = rows, downloadedIds = rows.map { it.songId }.toSet())
                }
        }
    }

    /** Create a local playlist; blank names are ignored. */
    fun createPlaylist(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch { runCatching { container.libraryRepository.createPlaylist(trimmed) } }
    }

    /** Toggle a song's like; used by History rows. */
    fun toggleLike(item: SongItem) {
        val currentlyLiked = item.id in state.likedIds
        viewModelScope.launch {
            runCatching { container.libraryRepository.toggleLike(item, currentlyLiked) }
        }
    }

    /**delete a download (file + index row). */
    fun removeDownload(songId: String) {
        container.downloader.remove(songId)
    }

    /**
     * Import an external playlist link into a new local playlist: read the service,
     * match every track to a YouTube Music song (4 searches in parallel) and store them.
     * Progress lands in [importPhase] for the dialog.
     */
    fun importPlaylist(link: String) {
        if (link.isBlank() || importJob?.isActive == true) return
        importJob = viewModelScope.launch {
            importPhase = ImportPhase.Reading
            try {
                val imported = container.playlistImporter.fetch(link)
                val tracks = imported.tracks
                val matched = arrayOfNulls<SongItem>(tracks.size)
                val semaphore = Semaphore(4)
                var done = 0
                coroutineScope {
                    tracks.forEachIndexed { index, track ->
                        launch {
                            semaphore.withPermit {
                                matched[index] = runCatching {
                                    container.playlistImporter.match(track)
                                }.getOrNull()
                                done++
                                importPhase = ImportPhase.Matching(done, tracks.size)
                            }
                        }
                    }
                }
                // Two different imported tracks must never collapse into one song: when the
                // matcher picked the same song twice (e.g. two "Babydoll" tracks by different
                // artists), rematch the later track with the already used songs blocked.
                val used = mutableSetOf<String>()
                for (index in tracks.indices) {
                    val song = matched[index] ?: continue
                    if (used.add(song.id)) continue
                    val retry = runCatching {
                        container.playlistImporter.match(tracks[index], excludeIds = used.toSet())
                    }.getOrNull()
                    if (retry != null && used.add(retry.id)) matched[index] = retry
                }
                val songs = matched.filterNotNull()
                if (songs.isEmpty()) {
                    importPhase = ImportPhase.Failed(
                        "No tracks were found on YouTube Music. Try another playlist."
                    )
                    return@launch
                }
                val name = imported.name.ifBlank { "Imported playlist" }
                val playlistId = container.libraryRepository.createPlaylist(name)
                songs.forEach { container.libraryRepository.addToPlaylist(playlistId, it) }
                importPhase = ImportPhase.Done(
                    playlistId = playlistId,
                    playlistName = name,
                    matched = songs.size,
                    total = tracks.size,
                    truncated = imported.originalCount > tracks.size,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                importPhase = ImportPhase.Failed(e.message ?: "Import failed.")
            }
        }
    }

    /** Close the import dialog and stop any running import. */
    fun dismissImport() {
        importJob?.cancel()
        importJob = null
        importPhase = ImportPhase.Idle
    }
}
