package com.velvet.app.ui.category

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.velvet.app.data.AppContainer
import com.velvet.app.ui.components.ArtworkImage
import com.velvet.app.ui.components.CollapsingTopBar
import com.velvet.app.ui.components.EmptyState
import com.velvet.app.ui.components.ErrorState
import com.velvet.app.ui.components.LoadingState
import com.velvet.app.ui.components.SongRow
import com.velvet.app.ui.components.shelfEdgeFade
import com.velvet.core.CategoryItem
import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.classifiedKind

/**
 * Mood/genre category page (A2): browsed sections rendered as song rows (playable Songs)
 * and artwork card shelves (albums/playlists open the collection page; artists open theirs).
 * Video/podcast/live rows are parsed but not surfaced.
 */
@Composable
fun CategoryScreen(
    container: AppContainer,
    seed: CategoryItem,
    onBack: () -> Unit,
    onPlayItems: (List<SongItem>, Int) -> Unit,
    onPlayNext: (SongItem) -> Unit,
    onAddToQueue: (SongItem) -> Unit,
    onOpenCollection: (SongItem) -> Unit,
    onOpenArtist: (SongItem) -> Unit,
) {
    val viewModel = remember(seed.browseId, seed.params) { CategoryViewModel(container, seed) }
    val state = viewModel.state
    val page = state.page
    val title = page?.header?.title?.ifBlank { seed.title } ?: seed.title
    val scrollState = rememberScrollState()
    val collapseAt = with(LocalDensity.current) { 72.dp.roundToPx() }
    val collapsed by remember { derivedStateOf { scrollState.value > collapseAt } }

    Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(
                // Insets come from the Scaffold content (this page sits inside it).
                modifier = Modifier.fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp),
            ) {
                // Room for the overlaid top bar until it collapses.
                Spacer(Modifier.height(56.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            val subtitle = page?.header?.subtitle.orEmpty()
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 3.dp),
                )
            }
            // §5: Play all across this category's playable songs, when present.
            val allSongs = page?.sections.orEmpty().flatMap { section ->
                section.items.filter {
                    it.classifiedKind == ItemKind.SONG && it.isPlayable
                }
            }
            if (allSongs.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Button(onClick = { onPlayItems(allSongs, 0) }) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Play all")
                }
            }
            Spacer(Modifier.height(20.dp))

            when {
                state.loading -> LoadingState("Loading category...")
                state.error != null -> ErrorState(state.error) { viewModel.load() }
                page == null || page.sections.all { it.items.isEmpty() } ->
                    EmptyState("Nothing to show here yet.")
                else -> {
                    page.sections.forEach { section ->
                        val songs = section.items.filter {
                            it.classifiedKind == ItemKind.SONG && it.isPlayable
                        }
                        val cards = section.items.filter {
                            it.classifiedKind in setOf(
                                ItemKind.ALBUM, ItemKind.SINGLE, ItemKind.EP, ItemKind.PLAYLIST
                            )
                        }
                        val artists = section.items.filter { it.classifiedKind == ItemKind.ARTIST }
                        if (songs.isEmpty() && cards.isEmpty() && artists.isEmpty()) return@forEach
                        val sectionTitle = section.title
                        if (!sectionTitle.isNullOrBlank()) {
                            Text(sectionTitle, style = MaterialTheme.typography.titleLarge)
                            Spacer(Modifier.height(12.dp))
                        }
                        songs.forEachIndexed { index, song ->
                            SongRow(
                                item = song,
                                onClick = { onPlayItems(songs, index) },
                                onPlayNext = { onPlayNext(song) },
                                onAddToQueue = { onAddToQueue(song) },
                            )
                        }
                        if (cards.isNotEmpty()) {
                            LazyRow(
                                modifier = Modifier.shelfEdgeFade(MaterialTheme.colorScheme.background),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(cards) { card ->
                                    Column(
                                        modifier = Modifier.width(144.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { onOpenCollection(card) },
                                    ) {
                                        ArtworkImage(card.thumbnailUrl, 144.dp)
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = card.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(start = 3.dp),
                                        )
                                        val sub = card.displaySubtitle.ifBlank { card.subtitle.trim() }
                                        if (sub.isNotBlank()) {
                                            Text(
                                                text = sub,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(start = 3.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (artists.isNotEmpty()) {
                            LazyRow(
                                modifier = Modifier.shelfEdgeFade(MaterialTheme.colorScheme.background),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                items(artists) { artist ->
                                    Column(
                                        modifier = Modifier.width(112.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { onOpenArtist(artist) },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        ArtworkImage(artist.thumbnailUrl, 104.dp)
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = artist.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
            // Clear the floating mini-player above the nav.
            Spacer(Modifier.height(96.dp))
            }
            CollapsingTopBar(
                title = title,
                collapsed = collapsed,
                onBack = onBack,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}
