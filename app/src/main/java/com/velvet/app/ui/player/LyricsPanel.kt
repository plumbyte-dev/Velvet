package com.velvet.app.ui.player

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velvet.app.playback.PlayerConnection
import com.velvet.core.SongItem
import com.velvet.core.lyrics.LyricLine
import com.velvet.core.lyrics.LyricsQuery
import com.velvet.core.lyrics.LyricsRepository
import com.velvet.core.lyrics.LyricsResult
import kotlinx.coroutines.delay
import kotlin.math.abs

/** What the player's lyric area is showing right now. */
internal sealed interface LyricsUiState {
    data object Loading : LyricsUiState
    data object NotFound : LyricsUiState
    data class Ready(val result: LyricsResult) : LyricsUiState
}

/**
 * Load lyrics for [song] once lyrics are actually wanted ([enabled]),
 * reloading whenever the track changes or [retryKey] is bumped by a "Try
 * again". Nothing is fetched while the panel is closed. The repository caches
 * answers per recording, so reopening the same song is instant; a retry
 * evicts the cached miss first.
 */
@Composable
internal fun rememberLyricsState(
    repository: LyricsRepository?,
    song: SongItem?,
    durationMs: Long,
    retryKey: Int,
    enabled: Boolean,
): LyricsUiState {
    var state by remember { mutableStateOf<LyricsUiState>(LyricsUiState.Loading) }
    LaunchedEffect(repository, song?.id, retryKey, enabled) {
        if (!enabled) return@LaunchedEffect
        if (repository == null || song == null || song.id.isBlank()) {
            state = LyricsUiState.NotFound
            return@LaunchedEffect
        }
        val query = LyricsQuery(
            videoId = song.id,
            title = song.title,
            artist = song.artist.ifBlank { song.subtitle },
            durationMs = song.durationMs ?: durationMs,
            album = song.albumRef?.title,
        )
        if (retryKey > 0) repository.evict(query)
        state = LyricsUiState.Loading
        val result = runCatching { repository.lyrics(query) }.getOrNull()
        state = if (result == null) LyricsUiState.NotFound else LyricsUiState.Ready(result)
    }
    return state
}

/**
 * Playback position at frame rate, for the lyric sweep.
 *
 * Polls the controller every 250 ms and interpolates with the wall clock in
 * between, so the highlight moves every frame without a binder call per
 * frame. Jumps (seeks, skips) are corrected by the next poll.
 */
@Composable
internal fun rememberSmoothPosition(connection: PlayerConnection, active: Boolean): Long {
    var position by remember { mutableLongStateOf(connection.positionMs()) }
    LaunchedEffect(active, connection.controller) {
        if (!active) {
            position = connection.positionMs()
            return@LaunchedEffect
        }
        var base = connection.positionMs()
        var duration = connection.durationMs()
        var playing = connection.isPlaying
        var polledAt = SystemClock.elapsedRealtime()
        while (true) {
            // Frames while playing (smooth sweep); a slow tick while paused,
            // so a paused player doesn't wake the choreographer every frame.
            if (playing) withFrameNanos { } else delay(250)
            val now = SystemClock.elapsedRealtime()
            if (now - polledAt >= 250) {
                base = connection.positionMs()
                duration = connection.durationMs()
                playing = connection.isPlaying
                polledAt = now
            }
            val estimate = if (playing) base + (now - polledAt) else base
            position = if (duration > 0) estimate.coerceIn(0L, duration) else estimate
        }
    }
    return position
}

/**
 * The lyric area. Timed lyrics scroll themselves, keep the sung line centred
 * and light it word by word where the provider timed words; a tap on a line
 * seeks to it. Plain-text lyrics stay manually scrollable.
 */
@Composable
internal fun LyricsPanel(
    state: LyricsUiState,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        LyricsUiState.Loading -> CenteredMessage(modifier) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Finding lyrics...",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f),
            )
        }
        LyricsUiState.NotFound -> CenteredMessage(modifier) {
            Text(
                text = "No lyrics found for this song.",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRetry) {
                Text("Try again", color = MaterialTheme.colorScheme.primary)
            }
        }
        is LyricsUiState.Ready -> {
            if (state.result.isTimed) {
                SyncedLyrics(
                    result = state.result,
                    positionMs = positionMs,
                    onSeek = onSeek,
                    modifier = modifier,
                )
            } else {
                PlainLyrics(result = state.result, modifier = modifier)
            }
        }
    }
}

@Composable
private fun CenteredMessage(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

@Composable
private fun SyncedLyrics(
    result: LyricsResult,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lines = result.lines
    val activeIndex = lines.activeIndexAt(positionMs)
    val listState = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val dragged by listState.interactionSource.collectIsDraggedAsState()

    // A manual drag pauses auto-centering; it comes back shortly after the
    // finger (and the fling it started) is done. Programmatic scrolls never
    // count as manual, so the panel's own centering can't switch it off.
    LaunchedEffect(dragged) {
        if (dragged) {
            follow = false
        } else {
            delay(2_500)
            follow = true
        }
    }

    // Auto-sync the view to the song: the line being sung is always the one
    // held in the middle of the panel.
    LaunchedEffect(activeIndex, follow) {
        if (!follow || activeIndex < 0) return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == activeIndex }) {
            listState.animateScrollToItem(activeIndex)
        }
        centerItem(listState, activeIndex)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // Half the viewport of padding on both ends lets the first and last
        // lines reach the middle; the exact centering is done after layout.
        val centerPad = maxHeight / 2
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = centerPad, bottom = centerPad, start = 4.dp, end = 4.dp),
        ) {
            itemsIndexed(lines) { index, line ->
                LyricRow(
                    line = line,
                    active = index == activeIndex,
                    distance = if (activeIndex >= 0) abs(index - activeIndex) else Int.MAX_VALUE,
                    positionMs = positionMs,
                    onClick = { if (line.timeMs > 0) { follow = true; onSeek(line.timeMs) } },
                )
            }
        }
    }
}

/**
 * Scrolls [index] so its middle sits exactly on the viewport's middle.
 * Measured from the real layout, because lines differ in height (wrapping,
 * font size) and a fixed offset would only ever be approximately centred.
 */
private suspend fun centerItem(state: LazyListState, index: Int) {
    repeat(2) {
        val layout = state.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return
        val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
        val itemCenter = item.offset + item.size / 2f
        val delta = itemCenter - viewportCenter
        if (abs(delta) < 2f) return
        state.animateScrollBy(delta, tween(durationMillis = 280))
    }
}

@Composable
private fun LyricRow(
    line: LyricLine,
    active: Boolean,
    distance: Int,
    positionMs: Long,
    onClick: () -> Unit,
) {
    val targetAlpha = when {
        active -> 1f
        distance == 1 -> 0.55f
        distance == 2 -> 0.36f
        else -> 0.24f
    }
    val alpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = 220),
        label = "lyricAlpha",
    )
    val fontSize by animateFloatAsState(
        targetValue = if (active) 26f else 20f,
        animationSpec = tween(durationMillis = 220),
        label = "lyricSize",
    )

    val display: AnnotatedString = when {
        active && line.isWordSynced -> line.highlightedAt(positionMs)
        line.isGap -> AnnotatedString("♪")
        else -> AnnotatedString(line.text)
    }

    Text(
        text = display,
        style = MaterialTheme.typography.headlineSmall.copy(
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.3f).sp,
            fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Bold,
        ),
        color = Color.White.copy(alpha = alpha),
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = line.timeMs > 0, onClick = onClick)
            .padding(vertical = 10.dp),
    )
}

@Composable
private fun PlainLyrics(result: LyricsResult, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize()) {
        Text(
            text = "Not synced - scroll to read",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.5f),
            modifier = Modifier.padding(bottom = 8.dp),
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            itemsIndexed(result.lines) { _, line ->
                if (line.isGap) {
                    Spacer(Modifier.height(12.dp))
                } else {
                    Text(
                        text = line.text,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/** Last line whose stamp has passed, or -1 before the first one. */
private fun List<LyricLine>.activeIndexAt(positionMs: Long): Int =
    indexOfLast { it.timeMs <= positionMs }

/**
 * The active line with its words lit as they are sung: sung words full white,
 * the word being sung now ramping up, the rest dimmed. Character spans are
 * walked from where the previous word ended, so a repeated word lines up
 * with its own occurrence.
 */
private fun LyricLine.highlightedAt(positionMs: Long): AnnotatedString = buildAnnotatedString {
    if (words.isEmpty()) {
        append(text)
        return@buildAnnotatedString
    }
    val dim = Color.White.copy(alpha = 0.38f)
    val lit = Color.White
    var cursor = 0
    words.forEach { word ->
        val start = text.indexOf(word.text, cursor).takeIf { it >= 0 } ?: cursor
        val end = (start + word.text.length).coerceAtMost(text.length)
        if (start > cursor) append(text.substring(cursor, start))
        val span = when {
            positionMs >= word.endMs -> lit
            positionMs <= word.startMs -> dim
            else -> {
                val spanMs = (word.endMs - word.startMs).coerceAtLeast(1L)
                val through = (positionMs - word.startMs).toFloat() / spanMs
                androidx.compose.ui.graphics.lerp(dim, lit, through)
            }
        }
        withStyle(SpanStyle(color = span)) { append(text.substring(start, end)) }
        cursor = end
    }
    if (cursor < text.length) append(text.substring(cursor))
}
