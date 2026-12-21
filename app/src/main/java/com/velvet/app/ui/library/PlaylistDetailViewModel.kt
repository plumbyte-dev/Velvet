package com.velvet.app.ui.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velvet.app.data.AppContainer
import com.velvet.app.data.PlaylistEntity
import com.velvet.app.data.SongEntity
import com.velvet.app.data.toSongItem
import com.velvet.core.SongItem
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

data class PlaylistDetailUiState(
    val playlist: PlaylistEntity? = null,
    val songs: List<SongEntity> = emptyList(),
    val loaded: Boolean = false,
) {
    /** Playable rows in playlist order. */
    val items: List<SongItem> get() = songs.map { it.toSongItem() }
}

/** Local playlist detail state. entity + ordered songs from Room flows, edits via repository. */
class PlaylistDetailViewModel(
    private val container: AppContainer,
    private val playlistId: Long,
) : ViewModel() {
    var state by mutableStateOf(PlaylistDetailUiState())
        private set

    init {
        viewModelScope.launch {
            container.libraryRepository.playlist(playlistId)
                .catch { state = state.copy(loaded = true) }
                .collect { state = state.copy(playlist = it, loaded = true) }
        }
        viewModelScope.launch {
            container.libraryRepository.playlistSongs(playlistId)
                .catch { state = state.copy(loaded = true) }
                .collect { state = state.copy(songs = it, loaded = true) }
        }
    }

    fun rename(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch { runCatching { container.libraryRepository.renamePlaylist(playlistId, trimmed) } }
    }

    fun delete() {
        viewModelScope.launch { runCatching { container.libraryRepository.deletePlaylist(playlistId) } }
    }

    fun move(fromPosition: Int, toPosition: Int) {
        viewModelScope.launch {
            runCatching {
                container.libraryRepository.moveInPlaylist(
                    playlistId,
                    fromPosition,
                    toPosition
                )
            }
        }
    }

    fun remove(songId: String) {
        viewModelScope.launch { runCatching { container.libraryRepository.removeFromPlaylist(playlistId, songId) } }
    }

    /** Queue every song in the playlist for offline download (progress floaters come from the downloader). */
    fun downloadAll() {
        state.items.forEach { container.downloader.download(it) }
    }
}
