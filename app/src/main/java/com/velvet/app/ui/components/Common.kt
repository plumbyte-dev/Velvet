package com.velvet.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.classifiedKind

/**
 * Required inset handling for every screen/overlay (DESIGN_SYSTEM principle 1):
 * backgrounds may bleed behind system bars, content must not. Use on the outermost
 * content column of any full-screen surface, especially overlays outside the Scaffold.
 */
fun Modifier.screenInsets(): Modifier = this.statusBarsPadding().navigationBarsPadding()

/**
 * Swallows pointer input that no child handled, so taps on empty space in an
 * overlay (player, search panel, detail pages) can't reach the content underneath.
 * Only taps are consumed: having a pointer input node here already stops hit
 * testing from falling through to the siblings behind, while consuming every
 * unconsumed move (the previous implementation) cancelled scroll/drag gestures
 * inside the overlay - during touch-slop detection Compose's drag detector
 * waits for the Final pass and aborts when the move was consumed on Main
 * (see DragGestureDetector.awaitPointerSlopOrCancellation). That made swipes on
 * detail pages (artist albums, album track list, seek bar) randomly dead.
 */
fun Modifier.blockTouchesBehind(): Modifier = this.pointerInput(Unit) {
    detectTapGestures { }
}

/**
 * QA-27: right-edge fade for horizontal shelves so peeking items fade into the
 * background instead of being guillotined mid-glyph at the screen edge.
 * Pass the surface color the shelf sits on (usually colorScheme.background).
 */
fun Modifier.shelfEdgeFade(fadeColor: Color, fadeWidth: Dp = 56.dp): Modifier =
    drawWithContent {
        drawContent()
        val widthPx = fadeWidth.toPx()
        if (widthPx > 0f && size.width > widthPx) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, fadeColor),
                    startX = size.width - widthPx,
                    endX = size.width,
                ),
                topLeft = Offset(size.width - widthPx, 0f),
                size = Size(widthPx, size.height),
            )
        }
    }

/**
 * Icon button with unmissable press feedback: it squashes to 88% while pressed and shows
 * a ripple. Bare icons on dark backgrounds read as "not clickable" (user feedback), so
 * player-style buttons should use this (optionally with a circular surface behind the icon).
 */
@Composable
fun PressableIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    iconSize: Dp = 26.dp,
    buttonSize: Dp = 48.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "pressScale",
    )
    Box(
        modifier = modifier
            .size(buttonSize)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .then(if (backgroundColor != null) Modifier.background(backgroundColor, CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = LocalIndication.current) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * The one like affordance everywhere (mini-player, full player, song rows):
 * a hollow white heart when not liked, a filled teal heart when liked.
 * Pressing squashes it (via [PressableIconButton]); liking pops it with a spring
 * bounce, unliking dips it briefly. The pop only plays on an actual state flip,
 * not when an already-liked surface first composes.
 */
@Composable
fun LikeButton(
    isLiked: Boolean,
    onToggleLike: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    iconSize: Dp = 26.dp,
    buttonSize: Dp = 48.dp,
    unlikedTint: Color = Color.White,
) {
    var wasLiked by remember { mutableStateOf(isLiked) }
    val pop = remember { Animatable(1f) }
    LaunchedEffect(isLiked) {
        if (isLiked && !wasLiked) {
            pop.animateTo(1.35f, tween(durationMillis = 110))
            pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 380f))
        } else if (!isLiked && wasLiked) {
            pop.animateTo(0.82f, tween(durationMillis = 90))
            pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 380f))
        }
        wasLiked = isLiked
    }
    PressableIconButton(
        icon = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
        contentDescription = if (isLiked) "Unlike" else "Like",
        tint = if (isLiked) MaterialTheme.colorScheme.primary else unlikedTint,
        backgroundColor = backgroundColor,
        iconSize = iconSize,
        buttonSize = buttonSize,
        onClick = onToggleLike,
        modifier = modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value },
    )
}

/**
 * Now-playing state for row indicators (QA-33), provided once at the app root.
 * Lets every SongRow highlight the loaded track and turn its round button into
 * a true play/pause toggle without plumbing playback state through every screen.
 */
data class NowPlayingInfo(
    val songId: String? = null,
    val isPlaying: Boolean = false,
    val onTogglePlay: (() -> Unit)? = null,
)

val LocalNowPlayingInfo = compositionLocalOf { NowPlayingInfo() }

/**
 * The one yes/no confirmation for anything destructive: deleting, clearing,
 * removing. Question, one short line saying what will actually happen, and a
 * No / Yes pair - the same wording and button order on every screen.
 */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = "Yes",
    dismissLabel: String = "No",
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Box(
                    modifier = Modifier.size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(title, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text(dismissLabel) }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onConfirm,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Text(confirmLabel)
                    }
                }
            }
        }
    }
}

/**
 * The one back affordance (QA-23): 44dp for every surface. [onArtwork] selects
 * the translucent-on-artwork variant (heroes/player); on plain backgrounds the
 * arrow stands bare - no chip, no border - separated by spacing alone.
 */
@Composable
fun BackButton(
    onClick: () -> Unit,
    onArtwork: Boolean = false,
    modifier: Modifier = Modifier,
) {
    PressableIconButton(
        icon = Icons.AutoMirrored.Rounded.ArrowBack,
        contentDescription = "Back",
        tint = if (onArtwork) Color.White else MaterialTheme.colorScheme.onSurface,
        onClick = onClick,
        modifier = modifier,
        backgroundColor = if (onArtwork) Color.Black.copy(alpha = 0.45f) else null,
        iconSize = 24.dp,
        buttonSize = 44.dp,
    )
}

/**
 * Sticky top bar for detail pages (artist-style): transparent with a back chip
 * over the hero, turning solid with the page title once the content is scrolled.
 * [trailing] hosts page actions (e.g. the playlist overflow) so they stay reachable.
 */
@Composable
fun CollapsingTopBar(
    title: String,
    collapsed: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val barColor by animateColorAsState(
        targetValue = if (collapsed) MaterialTheme.colorScheme.surface else Color.Transparent,
        animationSpec = tween(250),
        label = "collapsingTopBar",
    )
    Row(
        modifier = modifier.fillMaxWidth().height(56.dp)
            .background(barColor).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onClick = onBack, onArtwork = !collapsed)
        if (collapsed) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        trailing?.invoke()
    }
}

/** Artwork image with a plain placeholder box and crossfade. No emoji anywhere in UI text. */@Composable
fun ArtworkImage(url: String?, size: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    if (url.isNullOrBlank()) {
        Box(
            modifier.size(size).clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
    } else {
        val context = LocalContext.current
        // Large displays (shelf cards, tiles) request the sharp variant; small rows keep the thumb.
        val loadUrl = if (size >= 120.dp) com.velvet.core.highResArtworkUrl(url) else url
        var displayUrl by remember(url, size) { mutableStateOf(loadUrl) }
        val request = remember(displayUrl) {
            ImageRequest.Builder(context).data(displayUrl).crossfade(true).build()
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onError = { if (displayUrl != url) displayUrl = url },
            modifier = modifier.size(size).clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
    }
}

/**
 * Borderless pill selector: selected = teal-to-cyan gradient (accent), unselected = soft
 * teal-tinted surface. No outline/border in either state.
 */
@Composable
fun FilterPill(text: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .semantics(mergeDescendants = true) {
                contentDescription = text
                stateDescription = if (selected) "Selected" else "Not selected"
            }
            .clickable(interactionSource = interaction, indication = null) { onClick() },
    ) {
        Box(
            modifier = if (selected) {
                Modifier.background(
                    brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
                    ),
                    shape = RoundedCornerShape(50),
                )
            } else {
                Modifier
            }
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * Standard song/catalogue row: artwork, title, cleaned artist subtitle, duration,
 * overflow menu (Play next / Add to queue) on playable rows.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    item: SongItem,
    onClick: () -> Unit,
    onPlayNext: () -> Unit = {},
    onAddToQueue: () -> Unit = {},
    leadingText: String? = null,
    /** When non-null, the long-press menu gains a Like/Unlike item (A2). */
    isLiked: Boolean = false,
    onToggleLike: (() -> Unit)? = null,
    /** When non-null, the long-press menu gains an "Add to playlist" item (A2). */
    onAddToPlaylist: (() -> Unit)? = null,
    /** Search results: small type pill on album/artist/playlist rows (songs stay clean). */
    showKindTag: Boolean = false,
) {
    var menuOpen by remember { mutableStateOf(false) }
    // QA-33/34: now-playing highlight + toggle; duration where the model has it.
    val nowPlaying = LocalNowPlayingInfo.current
    val isCurrent = nowPlaying.songId != null && item.id.isNotBlank() &&
        item.id == nowPlaying.songId
    val durationLabel = item.durationMs?.let { formatDurationMs(it) }
        ?: item.durationText?.takeIf {
            it.matches(Regex("""\d+:\d{2}(:\d{2})?"""))
        }
    // Search results: say what a catalogue row is (album/artist/playlist) at a glance.
    val kindLabel = if (showKindTag) {
        when (item.classifiedKind) {
            ItemKind.ALBUM, ItemKind.SINGLE, ItemKind.EP -> "ALBUM"
            ItemKind.ARTIST -> "ARTIST"
            ItemKind.PLAYLIST -> "PLAYLIST"
            else -> null
        }
    } else {
        null
    }
    Box {
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(
                color = if (isCurrent) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
                } else {
                    Color.Transparent
                },
                shape = RoundedCornerShape(12.dp),
            )
            // QA-32: one merged, labelled stop per row (inner buttons stay separate actions).
            .semantics(mergeDescendants = true) {
                contentDescription = buildString {
                    append(item.title)
                    if (item.displaySubtitle.isNotBlank()) append(" by ${item.displaySubtitle}")
                    if (durationLabel != null) append(", $durationLabel")
                    if (isCurrent) append(", now playing")
                    if (isLiked) append(", liked")
                }
            }
            // Deezer-style: long-press opens the options (the ⋮ button is gone).
            .combinedClickable(
                onClick = onClick,
                onLongClick = if (item.isPlayable) ({ menuOpen = true }) else null,
            )
            .padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingText != null) {
            Text(
                text = leadingText,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(28.dp),
            )
        }
        ArtworkImage(item.thumbnailUrl, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.displaySubtitle.isNotBlank()) {
                Text(
                    text = item.displaySubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (kindLabel != null) {
            Text(
                text = kindLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        if (durationLabel != null) {
            Text(
                text = durationLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(10.dp))
        }
        if (onToggleLike != null) {
            // Tappable heart: hollow white when not liked, filled when liked (pops on like).
            LikeButton(
                isLiked = isLiked,
                onToggleLike = onToggleLike,
                iconSize = 20.dp,
                buttonSize = 38.dp,
            )
            Spacer(Modifier.width(10.dp))
        } else if (isLiked) {
            // QA-09: persistent liked affordance (was invisible until menu reopened).
            Icon(
                Icons.Filled.Favorite,
                contentDescription = "Liked",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        if (item.isPlayable) {
            // Round button: plays the row's queue from this index; on the current
            // row it is a true play/pause toggle that does not restart it (QA-33).
            Box(
                modifier = Modifier.size(38.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(
                        if (isCurrent) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .clickable {
                        if (isCurrent && nowPlaying.onTogglePlay != null) {
                            nowPlaying.onTogglePlay.invoke()
                        } else {
                            onClick()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isCurrent && nowPlaying.isPlaying) PauseIcon else Icons.Filled.PlayArrow,
                    contentDescription = if (isCurrent) {
                        if (nowPlaying.isPlaying) "Pause" else "Resume"
                    } else {
                        "Play"
                    },
                    tint = if (isCurrent) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text("Play next") },
                onClick = { menuOpen = false; onPlayNext() },
            )
            DropdownMenuItem(
                text = { Text("Add to queue") },
                onClick = { menuOpen = false; onAddToQueue() },
            )
            if (onToggleLike != null) {
                DropdownMenuItem(
                    text = { Text(if (isLiked) "Unlike" else "Like") },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isLiked) Icons.Filled.Favorite
                                else Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            tint = if (isLiked) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = { menuOpen = false; onToggleLike() },
                )
            }
            if (onAddToPlaylist != null) {
                DropdownMenuItem(
                    text = { Text("Add to playlist") },
                    onClick = { menuOpen = false; onAddToPlaylist() },
                )
            }
        }
    }
    }
}

/** "m:ss" (or "h:mm:ss") for row durations (QA-14/34). */
fun formatDurationMs(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

// QA-15: loading/empty/error states sit in the upper-middle of the available
// space (lead spacer) instead of hugging the top edge over a void.
@Composable
fun LoadingState(message: String = "Loading...") {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.size(64.dp))
        CircularProgressIndicator()
        Spacer(Modifier.size(12.dp))
        Text(text = message, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun EmptyState(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.size(48.dp))
        Icon(
            MusicNoteIcon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
        Spacer(Modifier.size(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.size(16.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
fun ErrorState(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.size(48.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(16.dp))
        Button(onClick = onRetry) { Text("Retry") }
    }
}
