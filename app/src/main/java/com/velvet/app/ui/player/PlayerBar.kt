package com.velvet.app.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.velvet.app.playback.PlayerConnection
import com.velvet.app.ui.components.ArtworkImage
import com.velvet.app.ui.components.LikeButton
import com.velvet.app.ui.components.PauseIcon
import com.velvet.app.ui.components.PressableIconButton
import com.velvet.app.ui.components.rememberDominantColor
import kotlinx.coroutines.delay

/**
 * Persistent mini-player, Deezer-style: artwork-tinted background, artwork + title/artist,
 * heart and play/pause only. Tap opens the full player; a horizontal swipe skips
 * (left→right = previous, right→left = next).
 */
@Composable
fun PlayerBar(
    connection: PlayerConnection,
    onBarClick: () -> Unit,
    isLiked: Boolean = false,
    onToggleLike: (() -> Unit)? = null,
) {
    var progress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(connection.controller) {
        while (true) {
            val duration = connection.durationMs()
            progress = if (duration > 0) {
                (connection.positionMs().toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            delay(500)
        }
    }

    // Deezer-style: the bar takes its colour from the artwork (darkened for legibility).
    val dominant = rememberDominantColor(connection.currentArtworkUrl)
    val targetBackground = dominant?.let { lerp(MaterialTheme.colorScheme.surface, it, 0.35f) }
        ?: MaterialTheme.colorScheme.surface
    val background by animateColorAsState(
        targetValue = targetBackground,
        animationSpec = tween(600),
        label = "miniPlayerBackground",
    )
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }

    Surface(
        color = background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable { onBarClick() }
                    .pointerInput(connection) {
                        // Horizontal swipe = skip. detectHorizontalDragGestures consumes
                        // the movement past touch slop, which cancels the tap above - so
                        // tap (open player) and swipe (prev/next) never both fire.
                        var total = 0f
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (total > threshold) connection.previous()
                                else if (total < -threshold) connection.next()
                                total = 0f
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            total += dragAmount
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtworkImage(connection.currentArtworkUrl, 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = connection.currentTitle.ifBlank { "Nothing playing" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (connection.currentArtist.isNotBlank()) {
                        Text(
                            text = connection.currentArtist,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val errorText = connection.playbackError
                    if (errorText != null) {
                        Text(
                            text = errorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onToggleLike != null) {
                    // Hollow white heart when not liked, filled when liked, pops on like.
                    LikeButton(
                        isLiked = isLiked,
                        onToggleLike = onToggleLike,
                        iconSize = 24.dp,
                        buttonSize = 40.dp,
                    )
                }
                PressableIconButton(
                    icon = if (connection.isPlaying) PauseIcon else Icons.Filled.PlayArrow,
                    contentDescription = if (connection.isPlaying) "Pause" else "Play",
                    tint = MaterialTheme.colorScheme.primary,
                    backgroundColor = null,
                    iconSize = 24.dp,
                    buttonSize = 40.dp,
                    onClick = { connection.togglePlay() },
                )
            }
            // Thin progress hairline (no divider line used anywhere), teal-to-cyan gradient.
            Box(modifier = Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (progress > 0f) {
                    Box(
                        modifier = Modifier.fillMaxWidth(progress).height(3.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.secondary,
                                    )
                                )
                            )
                    )
                }
            }
        }
    }
}
