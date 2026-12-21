package com.velvet.app.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.velvet.app.ui.components.EmptyState
import com.velvet.app.ui.components.ErrorState
import com.velvet.app.ui.components.FilterPill
import com.velvet.app.ui.components.LoadingState
import com.velvet.app.ui.components.SongRow
import com.velvet.core.SearchFilter
import com.velvet.core.SongItem
import com.velvet.core.filterCatalogItems

private fun SearchFilter.labelText(): String = when (this) {
    // QA-13.1: ALL is songs-only by design (ADR-014), so it is labelled
    // honestly as "Songs" and the duplicate SONGS chip is not shown.
    SearchFilter.ALL -> "Songs"
    SearchFilter.SONGS -> "Songs"
    SearchFilter.ALBUMS -> "Albums"
    SearchFilter.ARTISTS -> "Artists"
    SearchFilter.PLAYLISTS -> "Playlists"
}

/**
 * Full search results section (M4 redesign): used inside the expanded search overlay.
 * The search field itself lives in the app header now (inline expansion, not a page).
 * Before any submit in this session it shows previous result songs and recent searches.
 */
@Composable
fun SearchResultsSection(
    viewModel: SearchViewModel,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onPlayNext: (SongItem) -> Unit,
    onAddToQueue: (SongItem) -> Unit,
    onNonPlayable: (SongItem) -> Unit,
    onAddToPlaylist: (SongItem) -> Unit = {},
    onCloseSearch: () -> Unit = {},
) {
    val state = viewModel.state
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        when {
            state.loading -> LoadingState("Searching...")

            state.error != null -> ErrorState(state.error) { viewModel.submit() }

            state.searched -> {
                val filterOptions = listOf(
                    SearchFilter.ALL,
                    SearchFilter.ALBUMS,
                    SearchFilter.ARTISTS,
                    SearchFilter.PLAYLISTS,
                )
                // Per-chip counts from the same labelled-tab filter the list uses.
                val counts = remember(state.allResults) {
                    filterOptions.associateWith { filterCatalogItems(state.allResults, it).size }
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    items(filterOptions) { filter ->
                        val count = counts[filter] ?: 0
                        FilterPill(
                            text = if (count > 0) "${filter.labelText()} $count" else filter.labelText(),
                            selected = state.filter == filter ||
                                (filter == SearchFilter.ALL && state.filter == SearchFilter.SONGS),
                            onClick = { viewModel.selectFilter(filter) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (state.visibleResults.isEmpty()) {
                    EmptyState(
                        message = "No results. Try different words.",
                        actionLabel = "Clear search",
                        onAction = {
                            viewModel.clearQuery()
                            onCloseSearch()
                        },
                    )
                } else {
                    val visible = state.visibleResults
                    Text(
                        text = "${state.filter.labelText()} · ${visible.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 96.dp),
                    ) {
                        itemsIndexed(visible) { index, item ->
                            SongRow(
                                item = item,
                                onClick = {
                                    if (item.isPlayable) onPlayItems(visible, index) else onNonPlayable(item)
                                },
                                onPlayNext = { onPlayNext(item) },
                                onAddToQueue = { onAddToQueue(item) },
                                onAddToPlaylist = { onAddToPlaylist(item) },
                                showKindTag = true,
                            )
                        }
                    }
                }
            }

            state.previousSongs.isNotEmpty() -> {
                // Songs actually clicked/played from previous searches. Never keywords.
                val previous = state.previousSongs
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 96.dp),
                ) {
                    itemsIndexed(previous) { index, item ->
                        SongRow(
                            item = item,
                            onClick = { onPlayItems(previous, index) },
                            onPlayNext = { onPlayNext(item) },
                            onAddToQueue = { onAddToQueue(item) },
                        )
                    }
                }
            }

            else -> EmptyState("Songs you play from search will appear here.")
        }
    }
}
