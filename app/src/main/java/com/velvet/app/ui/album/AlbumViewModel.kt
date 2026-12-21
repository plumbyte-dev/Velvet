package com.velvet.app.ui.album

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

data class AlbumUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val header: SongItem? = null,
    val tracks: List<SongItem> = emptyList(),
    val moreAlbums: List<SongItem> = emptyList(),
    val likedIds: Set<String> = emptySet(),
    /** Saved (hearted) album browseIds. */
    val likedAlbumIds: Set<String> = emptySet(),
)

/**
 * Album/playlist collection page state : loads `browsePage` for the collection browseId,
 * keeps classified Song tracks (album-page OMV rows count via the fixed-duration guard),
 * enriches blank bylines from the header artist, and collects more-albums cards.
 */
class AlbumViewModel(
    private val container: AppContainer,
    private val seed: SongItem,
) : ViewModel() {
    var state by mutableStateOf(AlbumUiState())
        private set

    init {
        viewModelScope.launch {
            container.libraryRepository.likedIds.catch { }.collect { state = state.copy(likedIds = it.toSet()) }
        }
        viewModelScope.launch {
            container.libraryRepository.likedAlbumIds.catch { }.collect {
                state = state.copy(likedAlbumIds = it.toSet())
            }
        }
        load()
    }

    fun load() {
        val browseId = seed.browseId
        if (browseId.isNullOrBlank()) {
            state = state.copy(loading = false, error = "This page is unavailable.")
            return
        }
        state = state.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val page = container.youTube.browsePage(browseId, seed.browseParams)
                val header = page.header?.copy(browseId = browseId, browseParams = seed.browseParams)
                val headerArtist = header?.artistRefs?.firstOrNull()?.name
                val items = page.sections.flatMap { it.items }
                state = state.copy(
                    loading = false,
                    header = header,
                    // QA-04: album rows carry no per-track thumbnails — fall back to
                    // the album artwork (header, else seed) so rows, player, queue,
                    // notification and Library tiles never render blank boxes.
                    tracks = items.filter { it.classifiedKind == ItemKind.SONG && it.isPlayable }
                        .map { track ->
                            val filledThumb = track.thumbnailUrl
                                ?: header?.thumbnailUrl
                                ?: seed.thumbnailUrl
                            val filledSubtitle = if (track.subtitle.isBlank() &&
                                !headerArtist.isNullOrBlank()
                            ) {
                                headerArtist
                            } else {
                                track.subtitle
                            }
                            if (filledThumb != track.thumbnailUrl ||
                                filledSubtitle != track.subtitle
                            ) {
                                track.copy(thumbnailUrl = filledThumb, subtitle = filledSubtitle)
                            } else {
                                track
                            }
                        },
                    moreAlbums = items.filter {
                        it.classifiedKind in setOf(ItemKind.ALBUM, ItemKind.SINGLE, ItemKind.EP)
                    },
                )
            } catch (e: Exception) {
                state = state.copy(
                    loading = false,
                    error = "Could not load this page. Check your connection and try again.",
                )
            }
        }
    }

    fun toggleLike(item: SongItem) {
        val currentlyLiked = item.id in state.likedIds
        viewModelScope.launch {
            runCatching { container.libraryRepository.toggleLike(item, currentlyLiked) }
        }
    }

    /** Save/unsave this album (or one of the "Releases for you" cards). */
    fun toggleAlbumLike(item: SongItem) {
        val browseId = item.browseId ?: seed.browseId ?: return
        val currentlyLiked = browseId in state.likedAlbumIds
        viewModelScope.launch {
            runCatching {
                container.libraryRepository.toggleAlbumLike(
                    item.copy(browseId = browseId),
                    currentlyLiked,
                )
            }
        }
    }
}
