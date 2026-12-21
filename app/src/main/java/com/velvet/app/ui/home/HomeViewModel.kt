package com.velvet.app.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velvet.app.data.AppContainer
import com.velvet.app.data.ForYouResult
import com.velvet.app.data.PlayEventEntity
import com.velvet.app.data.PlaylistPreviewThumb
import com.velvet.app.data.PlaylistWithCount
import com.velvet.app.data.normalizeArtistKey
import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.Surface
import com.velvet.core.recommendableOn
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A locally assembled collection opened as a page (Your mix, Discover). */
data class MixCollection(
    val title: String,
    val subtitle: String,
    val items: List<SongItem>,
    val coverUrls: List<String?> = emptyList(),
)

data class HomeUiState(
    val loading: Boolean = true,
    val browseItems: List<SongItem> = emptyList(),
    val browseError: String? = null,
    val recentEvents: List<PlayEventEntity> = emptyList(),
    /** Moods & genres category groups (A2); empty while loading or on failure. */
    val categories: List<com.velvet.core.CategoryGroup> = emptyList(),
    /** Local playlists + collage thumbs (A2, live from Room for the home playlists shelf). */
    val playlists: List<PlaylistWithCount> = emptyList(),
    val previewThumbs: List<PlaylistPreviewThumb> = emptyList(),
    /** Locally followed artist browseIds (boosts the artist tiles). */
    val followedIds: Set<String> = emptySet(),
    /** Taste-ranked picks behind the mixes and the Your mix tile. */
    val forYouItems: List<SongItem> = emptyList(),
    val forYouLoading: Boolean = false,
    /** Per-song explanation from the ranker ("Because you listened to X"). */
    val forYouReasons: Map<String, String> = emptyMap(),
    /** Home-feed songs by artists outside the taste profile (Discover tile). */
    val discoverItems: List<SongItem> = emptyList(),
    /** Normalized artist name -> browseId from the local artists catalogue. */
    val knownArtistIds: Map<String, String> = emptyMap(),
) {
    /** Honest shelf subtitle: the strongest explanation, else the generic one. */
    val forYouSubtitle: String
        get() = forYouReasons.values.firstOrNull { it.startsWith("Because you listened to ") }
            ?: "Built from what you play, like and follow"

    /** Distinct recent songs, newest first (Jump back in shelf). */
    val jumpBackItems: List<SongItem>
        get() = recentEvents
            .distinctBy { it.songId }
            .take(10)
            .map { it.toSongItem() }

    /** Most played songs, most total listening time first. */
    val mostPlayedItems: List<SongItem>
        get() = recentEvents
            .groupBy { it.songId }
            .values
            .map { events -> events.maxByOrNull { it.playedAtMs }!! }
            .sortedByDescending { song ->
                recentEvents.filter { it.songId == song.songId }.sumOf { it.durationMs }
            }
            .take(10)
            .map { it.toSongItem() }

    /** The gradient "Your mix" tile: the ranked pool, or heavy rotation before any ranking. */
    val yourMixItems: List<SongItem>
        get() = forYouItems.ifEmpty { mostPlayedItems }

    /** Your mix opened as a page (like a playlist). */
    val yourMix: MixCollection?
        get() = yourMixItems.takeIf { it.isNotEmpty() }?.let {
            MixCollection(
                title = "Your mix",
                subtitle = "Ranked from what you play, like and follow",
                items = it,
                coverUrls = it.mapNotNull { song -> song.thumbnailUrl }.distinct().take(4),
            )
        }

    /** Discover opened as a page (like a playlist). */
    val discoverMix: MixCollection?
        get() = discoverItems.takeIf { it.isNotEmpty() }?.let {
            MixCollection(
                title = "Discover",
                subtitle = "Artists outside your usual rotation",
                items = it,
                coverUrls = it.mapNotNull { song -> song.thumbnailUrl }.distinct().take(4),
            )
        }

    /**
     * One tile per distinct artist from history + browse, followed artists first.
     * Only artists with a known browseId are kept: every tile opens its artist page.
     */
    val artistTiles: List<SongItem>
        get() {
            val seen = mutableSetOf<String>()
            val out = mutableListOf<SongItem>()
            for (candidate in mostPlayedItems + jumpBackItems + browseItems) {
                val name = candidate.artist.trim()
                if (name.isEmpty() || !seen.add(name.lowercase())) continue
                val browseId = candidate.artistRefs.firstOrNull()?.browseId
                    ?: knownArtistIds[normalizeArtistKey(name)]
                    ?: browseItems.firstNotNullOfOrNull { browse ->
                        browse.artistRefs.firstOrNull {
                            it.name.equals(name, ignoreCase = true)
                        }?.browseId
                    }
                if (browseId.isNullOrBlank()) continue
                out += SongItem(
                    id = "",
                    title = name,
                    thumbnailUrl = candidate.thumbnailUrl,
                    browseId = browseId,
                    kind = ItemKind.ARTIST,
                )
                if (out.size >= ARTIST_TILE_LIMIT) break
            }
            return out.sortedByDescending { it.browseId in followedIds }
        }

    private companion object {
        const val ARTIST_TILE_LIMIT = 10
    }
}

fun PlayEventEntity.toSongItem(): SongItem = SongItem(
    id = songId,
    title = title,
    subtitle = subtitle,
    thumbnailUrl = thumbnailUrl,
)

/** Home state: local stats (instant, offline-safe) plus the live browse feed. */
class HomeViewModel(private val container: AppContainer) : ViewModel() {
    var state by mutableStateOf(HomeUiState())
        private set

    init {
        load()
        // Listening history streams in live: a song played now shows up in Jump back in
        // straight away, without reloading Home.
        viewModelScope.launch {
            container.playEventDao.recentEvents(200)
                .catch { }
                .collect { events -> state = state.copy(recentEvents = events) }
        }
        // Local playlists stream in live (created/edited in Library update Home too).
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
            container.libraryRepository.followedIds
                .catch { }
                .collect { state = state.copy(followedIds = it.toSet()) }
        }
    }

    fun load() {
        state = state.copy(loading = true, browseError = null)
        viewModelScope.launch {
            val knownArtists = runCatching { container.artistDao.all() }
                .getOrDefault(emptyList())
                .associate { normalizeArtistKey(it.name) to it.browseId }
            state = state.copy(knownArtistIds = knownArtists)
            try {
                // Home surfaces show classified Songs only (videos/podcasts/live hidden).
                val browse = container.youTube.browse().recommendableOn(Surface.HOME)
                state = state.copy(browseItems = browse, browseError = null, loading = false)
            } catch (e: Exception) {
                state = state.copy(
                    loading = false,
                    browseError = "Could not load recommendations. Check your connection."
                )
            }
            // Failure just hides the section (Home stays usable offline).
            state = state.copy(
                categories = runCatching { container.youTube.categories() }.getOrDefault(emptyList())
            )
            // Needs the browse feed for its exploration pool, so it runs after the fetch.
            loadDiscover()
            refreshForYou()
        }
    }

    /** Discover tile: home-feed songs from artists the taste profile has never seen. */
    private fun loadDiscover() {
        viewModelScope.launch {
            val items = runCatching { container.recommendations.discover(state.browseItems) }
                .getOrDefault(emptyList())
            state = state.copy(discoverItems = items)
        }
    }

    /**
     * Re-roll the taste pool behind the mixes. Candidates: familiar likes/plays,
     * automix around the top seeds, and experiments from a long-tail seed plus the
     * browse feed; the ranker decides order and the 60/30/10 mix.
     */
    fun refreshForYou() {
        if (state.forYouLoading) return
        state = state.copy(forYouLoading = true)
        viewModelScope.launch {
            val result = runCatching {
                // 32 = four full 2x4 pages, so no page ever ends with a half-empty row.
                container.recommendations.forYouResult(limit = FOR_YOU_SIZE, explore = state.browseItems)
            }.getOrDefault(ForYouResult())
            state = state.copy(
                forYouItems = result.items,
                forYouReasons = result.reasons,
                forYouLoading = false,
            )
        }
    }

    private companion object {
        /** Four full 2x4 pages of songs. */
        const val FOR_YOU_SIZE = 32
    }
}
