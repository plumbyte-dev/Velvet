package com.velvet.app.ui.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.velvet.app.data.AppContainer
import com.velvet.core.ItemKind
import com.velvet.core.SearchFilter
import com.velvet.core.SongItem
import com.velvet.core.classifiedKind
import com.velvet.core.filterCatalogItems
import com.velvet.core.isPlayableSong
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    /** Matching playable tracks for the current typed query (live recommendations, not phrases). */
    val liveResults: List<SongItem> = emptyList(),
    val liveLoading: Boolean = false,
    /** Top matching artist from the live search (pinned row, QA-13.3). */
    val liveArtist: SongItem? = null,
    /** Live search failed (e.g. offline) — distinct from a genuine empty result (QA-31). */
    val liveFailed: Boolean = false,
    val allResults: List<SongItem> = emptyList(),
    val filter: SearchFilter = SearchFilter.ALL,
    val recentSearches: List<String> = emptyList(),
    val loading: Boolean = false,
    val searched: Boolean = false,
    /** Query the expanded results were submitted for (stale-typing detection, QA-13.4). */
    val submittedQuery: String = "",
    val error: String? = null,
    /** Songs actually clicked/played from previous searches, most recent first. */
    val previousSongs: List<SongItem> = emptyList(),
) {
    val visibleResults: List<SongItem> get() = filterCatalogItems(allResults, filter)
}

/**
 * Search state. Typing debounces 300ms into live suggestions; submit searches WEB_REMIX,
 * saves a recent search, and applies the selected chip filter client-side (see ADR in docs).
 */
class SearchViewModel(private val container: AppContainer) : ViewModel() {
    var state by mutableStateOf(SearchUiState())
        private set

    private var liveSearchJob: Job? = null

    init {
        viewModelScope.launch {
            val recents = runCatching { container.recentSearches() }.getOrDefault(emptyList())
            val previous = runCatching { container.previousSongs() }.getOrDefault(emptyList())
            state = state.copy(recentSearches = recents, previousSongs = previous)
        }
    }

    /**
     * Typing fetches matching TRACKS (not word/phrase suggestions): a debounced live search
     * whose playable results drive the compact panel recommendations.
     * A1: live panel is Songs only — the classified-song gate replaces the old isPlayable filter,
     * so UGC videos/podcast episodes no longer appear as tappable tracks.
     */
    fun onQueryChange(query: String) {
        state = state.copy(query = query, error = null)
        liveSearchJob?.cancel()
        if (query.isBlank()) {
            // QA-13.2: a cleared query resets the filter to the default.
            state = state.copy(
                liveResults = emptyList(), liveLoading = false,
                liveArtist = null, liveFailed = false, filter = SearchFilter.ALL,
            )
            return
        }
        state = state.copy(liveLoading = true)
        liveSearchJob = viewModelScope.launch {
            delay(300)
            val result = runCatching { container.youTube.search(query) }
            // Ignore stale results if the query changed while waiting.
            if (state.query != query) return@launch
            val all = result.getOrDefault(emptyList())
            if (result.isFailure) {
                // QA-31: a failed live search is NOT "no matching songs".
                state = state.copy(
                    liveResults = emptyList(), liveLoading = false,
                    liveArtist = null, liveFailed = true,
                )
                return@launch
            }
            val tracks = all.filter { it.isPlayableSong }.take(6)
            val artist = all.firstOrNull {
                it.classifiedKind == ItemKind.ARTIST && !it.browseId.isNullOrBlank()
            }
            state = state.copy(
                liveResults = tracks, liveLoading = false,
                liveArtist = artist, liveFailed = false,
            )
            hydrateLiveTracks(query, tracks)
        }
    }

    /**
     * QA-14: fill blank artist bylines on playable rows from the player author
     * (same mechanism the player uses), capped at 5 sequential fetches per list.
     */
    private fun hydrateLiveTracks(query: String, tracks: List<SongItem>) {
        val blanks = tracks.filter { it.isPlayable && it.artist.isBlank() }.take(5)
        if (blanks.isEmpty()) return
        viewModelScope.launch {
            var updated = tracks
            for (blank in blanks) {
                val author = runCatching { container.youTube.player(blank.id).author }
                    .getOrNull()?.replace(Regex("""\s*-\s*Topic$"""), "")?.trim()
                if (!author.isNullOrBlank() && state.query == query) {
                    updated = updated.map {
                        if (it.id == blank.id) it.copy(subtitle = author) else it
                    }
                    state = state.copy(liveResults = updated)
                }
            }
        }
    }

    /** Record a song the user actually clicked/played from search (most recent first, unique). */
    fun recordPlayed(song: SongItem) {
        if (!song.isPlayable) return
        val updated = (listOf(song) + state.previousSongs)
            .distinctBy { it.id }
            .take(10)
        state = state.copy(previousSongs = updated)
        viewModelScope.launch { container.savePreviousSongs(updated) }
    }

    fun submit(query: String = state.query) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        // QA-13.2: every new query starts from the default filter.
        state = state.copy(
            query = trimmed, loading = true, error = null,
            filter = SearchFilter.ALL, submittedQuery = trimmed,
        )
        viewModelScope.launch {
            container.addRecentSearch(trimmed)
            state = state.copy(recentSearches = runCatching { container.recentSearches() }.getOrDefault(emptyList()))
            try {
                val results = container.youTube.search(trimmed)
                // Deliberately NOT saved here: the compact panel shows only songs the user
                // actually clicked/played (see recordPlayed), never whole result lists or keywords.
                state = state.copy(allResults = results, loading = false, searched = true)
                hydrateSubmittedResults(trimmed, results)
            } catch (e: Exception) {
                state = state.copy(
                    loading = false, searched = true,
                    error = "Search failed. Check your connection and try again."
                )
            }
        }
    }

    /** QA-31: auto-retry a failed submitted search when connectivity returns. */
    fun retrySubmittedIfError() {
        if (state.error != null && state.submittedQuery.isNotBlank()) {
            submit(state.submittedQuery)
        }
    }

    private fun hydrateSubmittedResults(submitted: String, results: List<SongItem>) {
        val blanks = results.filter { it.isPlayable && it.artist.isBlank() }.take(5)
        if (blanks.isEmpty()) return
        viewModelScope.launch {
            var updated = results
            for (blank in blanks) {
                val author = runCatching { container.youTube.player(blank.id).author }
                    .getOrNull()?.replace(Regex("""\s*-\s*Topic$"""), "")?.trim()
                if (!author.isNullOrBlank() && state.submittedQuery == submitted) {
                    updated = updated.map {
                        if (it.id == blank.id) it.copy(subtitle = author) else it
                    }
                    state = state.copy(allResults = updated)
                }
            }
        }
    }

    fun selectFilter(filter: SearchFilter) {
        state = state.copy(filter = filter)
    }

    fun clearRecents() {
        viewModelScope.launch {
            container.clearRecentSearches()
            state = state.copy(recentSearches = emptyList())
        }
    }

    /** Clear the "Recently played" list shown in the compact search panel. */
    fun clearPreviousSongs() {
        state = state.copy(previousSongs = emptyList())
        viewModelScope.launch { container.clearPreviousSongs() }
    }

    fun clearQuery() {
        liveSearchJob?.cancel()
        state = state.copy(
            query = "", liveResults = emptyList(), liveLoading = false,
            liveArtist = null, liveFailed = false,
            searched = false, allResults = emptyList(), error = null,
            filter = SearchFilter.ALL, submittedQuery = "",
        )
    }
}
