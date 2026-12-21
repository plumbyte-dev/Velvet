package com.velvet.app.ui.artist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velvet.app.data.AppContainer
import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.classifiedKind
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

data class ArtistUiState(
    val loading: Boolean = true,
    val error: String? = null,
    /** Immersive page header (wide banner + monthly audience) when the browse response carried one. */
    val header: SongItem? = null,
    val topSongs: List<SongItem> = emptyList(),
    val albums: List<SongItem> = emptyList(),
    val singles: List<SongItem> = emptyList(),
    /** Playlists featuring the artist (Deezer shows these on the artist page). */
    val playlists: List<SongItem> = emptyList(),
    val related: List<SongItem> = emptyList(),
    /** Local follow state (A2 follows table). */
    val followed: Boolean = false,
    val likedIds: Set<String> = emptySet(),
    /** Saved (hearted) album browseIds. */
    val likedAlbumIds: Set<String> = emptySet(),
) {
    val isEmpty: Boolean get() = topSongs.isEmpty() && albums.isEmpty() && singles.isEmpty() && related.isEmpty()
}

/**
 * Artist page state (A1.1 tweak): loads the artist browse page by browseId and groups its
 * shelves by classified kind — Top songs are playable Songs only; Albums/Singles/Related come
 * from their catalogue kinds. Video/live shelves are parsed but deliberately not surfaced here.
 */
class ArtistViewModel(
    private val container: AppContainer,
    private val seed: SongItem,
) : ViewModel() {
    var state by mutableStateOf(ArtistUiState())
        private set

    init {
        viewModelScope.launch {
            container.libraryRepository.followedIds.catch { }.collect { ids ->
                state = state.copy(followed = seed.browseId != null && seed.browseId in ids)
            }
        }
        viewModelScope.launch {
            container.libraryRepository.likedIds.catch { }.collect { ids ->
                state = state.copy(likedIds = ids.toSet())
            }
        }
        viewModelScope.launch {
            container.libraryRepository.likedAlbumIds.catch { }.collect { ids ->
                state = state.copy(likedAlbumIds = ids.toSet())
            }
        }
        load()
    }

    /** Toggle local follow (A2), optimistic: flips immediately, repository persists. */
    fun toggleFollow() {
        val nowFollowed = !state.followed
        state = state.copy(followed = nowFollowed)
        viewModelScope.launch {
            runCatching { container.libraryRepository.toggleFollow(seed, !nowFollowed) }
                .onFailure { state = state.copy(followed = !nowFollowed) }
        }
    }

    fun toggleLike(item: SongItem) {
        val currentlyLiked = item.id in state.likedIds
        viewModelScope.launch {
            runCatching { container.libraryRepository.toggleLike(item, currentlyLiked) }
        }
    }

    /** Save/unsave an album card on this artist page. */
    fun toggleAlbumLike(item: SongItem) {
        val browseId = item.browseId ?: return
        val currentlyLiked = browseId in state.likedAlbumIds
        viewModelScope.launch {
            runCatching { container.libraryRepository.toggleAlbumLike(item, currentlyLiked) }
        }
    }

    fun load() {
        val browseId = seed.browseId
        if (browseId.isNullOrBlank()) {
            state = ArtistUiState(loading = false, error = "This artist page is unavailable.")
            return
        }
        state = state.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val page = container.youTube.browsePage(browseId)
                val items = page.sections.flatMap { it.items }
                val topSongs = items.filter { it.classifiedKind == ItemKind.SONG && it.isPlayable }
                state = state.copy(
                    loading = false,
                    header = page.header?.copy(browseId = browseId),
                    topSongs = topSongs,
                    albums = items.filter { it.classifiedKind == ItemKind.ALBUM },
                    singles = items.filter {
                        it.classifiedKind == ItemKind.SINGLE || it.classifiedKind == ItemKind.EP
                    },
                    playlists = items.filter { it.classifiedKind == ItemKind.PLAYLIST },
                    related = items.filter { it.classifiedKind == ItemKind.ARTIST },
                )
                // QA-14: fill blank top-song bylines from the player author (max 5).
                val blanks = topSongs.filter { it.artist.isBlank() }.take(5)
                if (blanks.isNotEmpty()) {
                    viewModelScope.launch {
                        var updated = topSongs
                        for (blank in blanks) {
                            val author = runCatching { container.youTube.player(blank.id).author }
                                .getOrNull()?.replace(Regex("""\s*-\s*Topic$"""), "")?.trim()
                            if (!author.isNullOrBlank()) {
                                updated = updated.map {
                                    if (it.id == blank.id) it.copy(subtitle = author) else it
                                }
                                state = state.copy(topSongs = updated)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                state = state.copy(
                    loading = false,
                    error = "Could not load this artist. Check your connection and try again.",
                )
            }
        }
    }
}
