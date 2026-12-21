package com.velvet.app.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.velvet.app.playback.PlayerConnection
import com.velvet.app.playback.StreamResolver
import com.velvet.app.ui.components.ArtworkImage
import com.velvet.app.ui.components.ConfirmDialog
import com.velvet.app.ui.components.DownloadIcon
import com.velvet.app.ui.components.DragHandleIcon
import com.velvet.app.ui.components.EmptyState
import com.velvet.app.ui.components.LikeButton
import com.velvet.app.ui.components.LyricsIcon
import com.velvet.app.ui.components.MusicNoteIcon
import com.velvet.app.ui.components.PauseIcon
import com.velvet.app.ui.components.PressableIconButton
import com.velvet.app.ui.components.QueueIcon
import com.velvet.app.ui.components.SkipNextIcon
import com.velvet.app.ui.components.SkipPreviousIcon
import com.velvet.app.ui.components.VideoIcon
import com.velvet.app.ui.components.blockTouchesBehind
import com.velvet.app.ui.components.rememberDominantColor
import com.velvet.app.ui.components.screenInsets
import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.YouTube
import com.velvet.core.highResArtworkUrl
import com.velvet.core.lyrics.LyricsRepository
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Immersive now-playing screen, Deezer-shaped: artwork-seeded gradient
 * background, a large rounded artwork card, secondary actions, seek bar,
 * centred title/artist and the transport row.
 *
 * The Lyrics pill under the transport flips the artwork area into the lyric
 * panel (see [LyricsPanel]): synced lines scroll themselves, the sung line
 * lights up - word by word where the provider timed words - and tapping a
 * line seeks.
 */
@Composable
fun NowPlayingScreen(
    connection: PlayerConnection,
    lyricsRepository: LyricsRepository? = null,
    youTube: YouTube? = null,
    streamResolver: StreamResolver? = null,
    onClose: () -> Unit,
    isLiked: Boolean = false,
    onToggleLike: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onOpenArtist: ((SongItem) -> Unit)? = null,
    isDownloaded: Boolean = false,
    isDownloading: Boolean = false,
    onToggleDownload: (() -> Unit)? = null,
) {
    val artworkUrl = connection.currentArtworkUrl
    val dominant = rememberDominantColor(artworkUrl)
    val targetBackground = dominant ?: MaterialTheme.colorScheme.surface
    val animatedBackground by animateColorAsState(
        targetValue = targetBackground,
        animationSpec = tween(durationMillis = 800),
        label = "playerBackground",
    )

    // Duration only: the seek bar drives position at frame rate itself. Assigning an
    // unchanged value to state does not recompose, so this costs one binder read per second.
    var durationMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(connection.controller, connection.currentIndex) {
        while (true) {
            durationMs = connection.durationMs()
            delay(1000)
        }
    }

    var showQueue by remember { mutableStateOf(false) }
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    var lyricsRetry by remember { mutableIntStateOf(0) }

    // In-player video: the video panel plays the song's YouTube video (merged video + audio)
    // while the audio player is paused; leaving video hands the position back to audio.
    var showVideo by rememberSaveable { mutableStateOf(false) }
    val videoControl = remember { VideoControl() }
    var videoSongId by rememberSaveable { mutableStateOf<String?>(null) }
    var videoStartMs by rememberSaveable { mutableLongStateOf(0L) }
    var videoPlayWhenReady by rememberSaveable { mutableStateOf(false) }
    // Song id whose audio position the video panel must write back when it leaves; cleared
    // when the user skips so an old position never seeks the next track.
    var videoRestoreSongId by rememberSaveable { mutableStateOf<String?>(null) }

    val currentSong = connection.queueItems.getOrNull(connection.currentIndex)
    val currentId = currentSong?.id.orEmpty()
    val videoActive = showVideo && currentId.isNotBlank()
    val lyricsState = rememberLyricsState(
        repository = lyricsRepository,
        song = currentSong,
        durationMs = durationMs,
        retryKey = lyricsRetry,
        enabled = showLyrics && !showVideo,
    )
    val lyricsPosition = rememberSmoothPosition(connection, active = showLyrics && !showVideo)
    val artistRef = remember(connection.queueItems, connection.currentIndex) {
        connection.queueItems.getOrNull(connection.currentIndex)?.artistRefs
            ?.firstOrNull { !it.browseId.isNullOrBlank() }
            ?: connection.queueItems.getOrNull(connection.currentIndex)?.artistRefs?.firstOrNull()
    }

    fun enterVideo() {
        if (currentId.isBlank()) return
        showLyrics = false
        videoSongId = currentId
        videoRestoreSongId = currentId
        videoStartMs = connection.positionMs()
        videoPlayWhenReady = connection.isPlaying
        if (connection.isPlaying) connection.pausePlayback()
        showVideo = true
    }

    // A new song while the video is on: start its video at the top, keep the play intent.
    LaunchedEffect(currentId, showVideo) {
        if (showVideo && currentId.isNotBlank() && currentId != videoSongId) {
            videoSongId = currentId
            videoRestoreSongId = currentId
            videoStartMs = 0L
            videoPlayWhenReady = videoControl.playWhenReady
        }
    }

    // Gradient from the artwork's dominant colour washed toward Velvet purple:
    // dominant -> purple-tinted mid -> deep purple-black.
    val gradientMid = lerp(animatedBackground, Color(0xFF3B1D6E), 0.55f)
    val gradientDeep = Color(0xFF0B0614)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .blockTouchesBehind()
            .background(
                Brush.verticalGradient(
                    listOf(animatedBackground, gradientMid, gradientDeep)
                )
            )
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .screenInsets()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            PlayerTopBar(
                // Context first (album/playlist/mix this queue came from). The song
                // title already sits under the artwork, so never repeat it here.
                title = connection.queueLabel ?: connection.currentArtist,
                onClose = onClose,
                onOpenQueue = { showQueue = true },
            )

            Spacer(Modifier.height(12.dp))

            // QA-02: landscape keeps the panel and controls side by side so every
            // transport control stays visible without scrolling. Portrait scrolls:
            // artwork/video/lyrics first, then the controls, then the artist card.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
                val landscape = maxWidth > maxHeight
                val boxMaxWidth = maxWidth
                val boxMaxHeight = maxHeight
                val onSeek: (Long) -> Unit = { ms ->
                    if (videoActive) videoControl.seekTo(ms) else connection.seekTo(ms)
                }
                val onVideoRestore: (String, Long, Boolean) -> Unit = { songId, pos, resume ->
                    if (videoRestoreSongId == songId && connection.currentSongId == songId) {
                        connection.seekTo(pos.coerceAtLeast(0L))
                        if (resume) connection.playPlayback() else connection.pausePlayback()
                    }
                }
                val onVideoEnded: () -> Unit = {
                    if (connection.currentIndex < connection.queueItems.lastIndex) {
                        videoRestoreSongId = null
                        connection.next()
                    } else {
                        showVideo = false
                    }
                }
                val onPrevious: () -> Unit = {
                    if (showVideo) videoRestoreSongId = null
                    connection.previous()
                }
                val onNext: () -> Unit = {
                    if (showVideo) videoRestoreSongId = null
                    connection.next()
                }
                val onToggleVideo: () -> Unit = { if (showVideo) showVideo = false else enterVideo() }
                val onToggleLyrics: () -> Unit = {
                    if (showLyrics) {
                        showLyrics = false
                    } else {
                        showVideo = false
                        showLyrics = true
                    }
                }
                if (landscape) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.weight(1.1f).fillMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            PlayerPanel(
                                artworkUrl = artworkUrl,
                                showLyrics = showLyrics && !showVideo,
                                showVideo = videoActive,
                                videoSongId = currentId,
                                videoStartMs = if (videoSongId == currentId) videoStartMs else 0L,
                                videoPlayWhenReady = if (videoSongId == currentId) videoPlayWhenReady else videoControl.playWhenReady,
                                videoControl = videoControl,
                                streamResolver = streamResolver,
                                onVideoRestore = onVideoRestore,
                                onVideoEnded = onVideoEnded,
                                onCloseVideo = { showVideo = false },
                                lyricsState = lyricsState,
                                lyricsPosition = lyricsPosition,
                                onSwipeDown = onClose,
                                onSeek = onSeek,
                                onRetryLyrics = { lyricsRetry++ },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f).fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            PlayerControlsColumn(
                                connection = connection,
                                isLiked = isLiked,
                                onToggleLike = onToggleLike,
                                onAddToPlaylist = onAddToPlaylist,
                                onOpenArtist = onOpenArtist,
                                isDownloaded = isDownloaded,
                                isDownloading = isDownloading,
                                onToggleDownload = onToggleDownload,
                                showVideo = showVideo,
                                onToggleVideo = onToggleVideo,
                                showLyrics = showLyrics && !showVideo,
                                onToggleLyrics = onToggleLyrics,
                                videoActive = videoActive,
                                videoControl = videoControl,
                                onPrevious = onPrevious,
                                onNext = onNext,
                                onSeek = onSeek,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            ArtistInfoSection(
                                youTube = youTube,
                                artistName = artistRef?.name?.takeIf { it.isNotBlank() } ?: connection.currentArtist,
                                artistBrowseId = artistRef?.browseId,
                                fallbackImageUrl = connection.currentArtworkUrl,
                                onOpenArtist = onOpenArtist,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    ) {
                        val side = minOf(boxMaxWidth, boxMaxHeight * 0.62f)
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            PlayerPanel(
                                artworkUrl = artworkUrl,
                                showLyrics = showLyrics && !showVideo,
                                showVideo = videoActive,
                                videoSongId = currentId,
                                videoStartMs = if (videoSongId == currentId) videoStartMs else 0L,
                                videoPlayWhenReady = if (videoSongId == currentId) videoPlayWhenReady else videoControl.playWhenReady,
                                videoControl = videoControl,
                                streamResolver = streamResolver,
                                onVideoRestore = onVideoRestore,
                                onVideoEnded = onVideoEnded,
                                onCloseVideo = { showVideo = false },
                                lyricsState = lyricsState,
                                lyricsPosition = lyricsPosition,
                                onSwipeDown = onClose,
                                onSeek = onSeek,
                                onRetryLyrics = { lyricsRetry++ },
                                modifier = Modifier.size(side),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        PlayerControlsColumn(
                            connection = connection,
                            isLiked = isLiked,
                            onToggleLike = onToggleLike,
                            onAddToPlaylist = onAddToPlaylist,
                            onOpenArtist = onOpenArtist,
                            isDownloaded = isDownloaded,
                            isDownloading = isDownloading,
                            onToggleDownload = onToggleDownload,
                            showVideo = showVideo,
                            onToggleVideo = onToggleVideo,
                            showLyrics = showLyrics && !showVideo,
                            onToggleLyrics = onToggleLyrics,
                            videoActive = videoActive,
                            videoControl = videoControl,
                            onPrevious = onPrevious,
                            onNext = onNext,
                            onSeek = onSeek,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ArtistInfoSection(
                            youTube = youTube,
                            artistName = artistRef?.name?.takeIf { it.isNotBlank() } ?: connection.currentArtist,
                            artistBrowseId = artistRef?.browseId,
                            fallbackImageUrl = connection.currentArtworkUrl,
                            onOpenArtist = onOpenArtist,
                            modifier = Modifier.padding(bottom = 24.dp),
                        )
                    }
                }
            }
        }
    }

    if (showQueue) {
        QueueSheet(connection = connection, onDismiss = { showQueue = false })
    }
}

/**
 * Top bar of the Deezer player: collapse (down), what is playing, and the
 * queue. The title block is centred like Deezer's "MIX INSPIRED BY" caption,
 * with the track name where the mix name sits.
 */
@Composable
private fun PlayerTopBar(
    title: String,
    onClose: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        PressableIconButton(
            icon = Icons.Filled.KeyboardArrowDown,
            contentDescription = "Close player",
            tint = Color.White,
            backgroundColor = Color.White.copy(alpha = 0.12f),
            iconSize = 26.dp,
            buttonSize = 40.dp,
            onClick = onClose,
        )
        Column(
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "NOW PLAYING",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFC4B5FD),
            )
            Text(
                text = title.ifBlank { "Nothing playing" },
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PressableIconButton(
            icon = QueueIcon,
            contentDescription = "Queue",
            tint = Color.White,
            backgroundColor = Color.White.copy(alpha = 0.12f),
            iconSize = 22.dp,
            buttonSize = 40.dp,
            onClick = onOpenQueue,
        )
    }
}

/** What the big panel above the controls shows right now. */
private enum class PlayerPanelMode { ARTWORK, LYRICS, VIDEO }

/**
 * The big area above the controls: artwork card, the lyrics panel once the Lyrics pill
 * is tapped, or the song's video once the Video pill is tapped. Crossfades between them.
 */
@Composable
private fun PlayerPanel(
    artworkUrl: String?,
    showLyrics: Boolean,
    showVideo: Boolean,
    videoSongId: String,
    videoStartMs: Long,
    videoPlayWhenReady: Boolean,
    videoControl: VideoControl,
    streamResolver: StreamResolver?,
    onVideoRestore: (String, Long, Boolean) -> Unit,
    onVideoEnded: () -> Unit,
    onCloseVideo: () -> Unit,
    lyricsState: LyricsUiState,
    lyricsPosition: Long,
    onSwipeDown: (() -> Unit)?,
    onSeek: (Long) -> Unit,
    onRetryLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mode = when {
        showVideo -> PlayerPanelMode.VIDEO
        showLyrics -> PlayerPanelMode.LYRICS
        else -> PlayerPanelMode.ARTWORK
    }
    AnimatedContent(
        targetState = mode,
        modifier = modifier,
        transitionSpec = {
            (fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.97f))
                .togetherWith(fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 1.02f))
        },
        label = "playerPanel",
    ) { panelMode ->
        when (panelMode) {
            PlayerPanelMode.LYRICS -> LyricsPanel(
                state = lyricsState,
                positionMs = lyricsPosition,
                onSeek = onSeek,
                onRetry = onRetryLyrics,
                modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            )
            PlayerPanelMode.VIDEO -> SongVideoPanel(
                songId = videoSongId,
                startPositionMs = videoStartMs,
                playWhenReady = videoPlayWhenReady,
                resolver = streamResolver,
                control = videoControl,
                onRestoreAudio = onVideoRestore,
                onEnded = onVideoEnded,
                onClose = onCloseVideo,
                modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            )
            PlayerPanelMode.ARTWORK -> ArtworkCard(
                artworkUrl = artworkUrl,
                onSwipeDown = onSwipeDown,
            )
        }
    }
}

/**
 * Deezer-style artwork card: one large rounded square with the sharp artwork.
 * Swipe down closes the player (the mini-player stays).
 */
@Composable
private fun ArtworkCard(
    artworkUrl: String?,
    onSwipeDown: (() -> Unit)?,
) {
    val sharpUrl = remember(artworkUrl) { highResArtworkUrl(artworkUrl) }
    var displayUrl by remember(artworkUrl) { mutableStateOf(sharpUrl) }

    var swipeTotal by remember { mutableFloatStateOf(0f) }
    val swipeThresholdPx = with(LocalDensity.current) { 120.dp.toPx() }
    val swipeModifier = if (onSwipeDown != null) {
        Modifier.pointerInput(onSwipeDown) {
            detectVerticalDragGestures(
                onDragStart = { swipeTotal = 0f },
                onDragEnd = {
                    if (swipeTotal > swipeThresholdPx) onSwipeDown()
                    swipeTotal = 0f
                },
                onDragCancel = { swipeTotal = 0f },
            ) { change, dragAmount ->
                if (dragAmount > 0f) {
                    change.consume()
                    swipeTotal += dragAmount
                }
            }
        }
    } else {
        Modifier
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().then(swipeModifier),
        contentAlignment = Alignment.Center,
    ) {
        val side = minOf(maxWidth, maxHeight)
        Box(
            modifier = Modifier
                .size(side)
                .shadow(24.dp, RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF1A1230)),
        ) {
            if (!artworkUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(displayUrl).crossfade(true).build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onError = { if (displayUrl != artworkUrl) displayUrl = artworkUrl },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = MusicNoteIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(56.dp),
                    )
                }
            }
        }
    }
}

/** White pill Deezer puts on the artwork corner: "Lyrics" / back to "Song". */
@Composable
private fun LyricsPill(
    showingLyrics: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xFF7C3AED))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics {
                contentDescription = if (showingLyrics) "Show artwork" else "Show lyrics"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = LyricsIcon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = if (showingLyrics) "Song" else "Lyrics",
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
        )
    }
}

/** The Video pill: flips the panel into the song's video player and back. */
@Composable
private fun VideoPill(
    showingVideo: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (showingVideo) Color(0xFF7C3AED) else Color.White.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics {
                contentDescription = if (showingVideo) "Hide video" else "Watch video"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = VideoIcon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = "Video",
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
        )
    }
}

/**
 * Everything under the artwork panel: secondary actions, seek, title/artist,
 * transport and the lyrics/video toggles.
 */
@Composable
private fun PlayerControlsColumn(
    connection: PlayerConnection,
    isLiked: Boolean,
    onToggleLike: (() -> Unit)?,
    onAddToPlaylist: (() -> Unit)?,
    onOpenArtist: ((SongItem) -> Unit)?,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onToggleDownload: (() -> Unit)?,
    showLyrics: Boolean,
    onToggleLyrics: () -> Unit,
    modifier: Modifier = Modifier,
    showVideo: Boolean = false,
    onToggleVideo: () -> Unit = {},
    videoActive: Boolean = false,
    videoControl: VideoControl? = null,
    onPrevious: () -> Unit = { connection.previous() },
    onNext: () -> Unit = { connection.next() },
    onSeek: (Long) -> Unit = { connection.seekTo(it) },
) {
    val artistItem = remember(connection.queueItems, connection.currentIndex) {
        val ref = connection.queueItems.getOrNull(connection.currentIndex)
            ?.artistRefs?.firstOrNull()
        if (ref != null && !ref.browseId.isNullOrBlank()) {
            SongItem(
                id = "",
                title = ref.name,
                thumbnailUrl = connection.currentArtworkUrl,
                browseId = ref.browseId,
                kind = ItemKind.ARTIST,
            )
        } else {
            null
        }
    }
    val artistClickable = artistItem != null && onOpenArtist != null

    Column(modifier = modifier) {
        // Left-aligned title + artist, with the secondary actions inline on the right.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = connection.currentTitle.ifBlank { "Nothing playing" },
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (connection.currentArtist.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = connection.currentArtist,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (artistClickable) {
                            Color(0xFFC4B5FD)
                        } else {
                            Color.White.copy(alpha = 0.7f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.then(
                            if (artistClickable) {
                                Modifier.clickable { onOpenArtist(artistItem) }
                                    .semantics { contentDescription = "${connection.currentArtist}, artist page" }
                            } else {
                                Modifier
                            }
                        ),
                    )
                }
            }
            if (onToggleLike != null || onAddToPlaylist != null || onToggleDownload != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onToggleLike != null) {
                        LikeButton(
                            isLiked = isLiked,
                            onToggleLike = onToggleLike,
                            iconSize = 24.dp,
                            buttonSize = 42.dp,
                            modifier = Modifier.semantics {
                                stateDescription = if (isLiked) "Liked" else "Not liked"
                            },
                        )
                    }
                    if (onAddToPlaylist != null) {
                        PressableIconButton(
                            icon = Icons.Filled.Add,
                            contentDescription = "Add to playlist",
                            tint = Color.White,
                            onClick = onAddToPlaylist,
                            iconSize = 24.dp,
                            buttonSize = 42.dp,
                        )
                    }
                    if (onToggleDownload != null) {
                        DownloadActionButton(
                            isDownloaded = isDownloaded,
                            isDownloading = isDownloading,
                            onClick = onToggleDownload,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        VelvetSeekBar(
            connection = connection,
            videoActive = videoActive,
            videoControl = videoControl,
            onSeek = onSeek,
        )
        Spacer(Modifier.height(14.dp))
        ControlsRow(
            connection = connection,
            videoActive = videoActive,
            videoControl = videoControl,
            onPrevious = onPrevious,
            onNext = onNext,
        )
        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VideoPill(showingVideo = showVideo, onClick = onToggleVideo)
            LyricsPill(showingLyrics = showLyrics, onClick = onToggleLyrics)
        }

        val errorText = connection.playbackError
        if (errorText != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * The download action with its own three states: idle (download arrow),
 * downloading (the arrow under a progress ring) and downloaded (a check).
 * It squashes while pressed and pops when the download lands, so the press is
 * never silent - this replaces the old "Downloading X..." / "Removed X"
 * floater messages.
 */
@Composable
private fun DownloadActionButton(
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "downloadPress",
    )
    // Pop when the download completes: the check lands with a small bounce.
    val pop = remember { Animatable(1f) }
    var wasDownloaded by remember { mutableStateOf(isDownloaded) }
    LaunchedEffect(isDownloaded) {
        if (isDownloaded && !wasDownloaded) {
            pop.animateTo(1.3f, tween(durationMillis = 130))
            pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 420f))
        }
        wasDownloaded = isDownloaded
    }
    val scale = pressScale * pop.value

    Box(
        modifier = Modifier
            .size(44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = !isDownloading,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        when {
            isDownloading -> {
                Icon(
                    imageVector = DownloadIcon,
                    contentDescription = "Downloading",
                    tint = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(22.dp),
                )
                CircularProgressIndicator(
                    modifier = Modifier.size(34.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            isDownloaded -> Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = DownloadIcon,
                    contentDescription = "Downloaded",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
            else -> Icon(
                imageVector = DownloadIcon,
                contentDescription = "Download",
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/**
 * Deezer-style transport: a plain, large white play/pause triangle flanked by
 * prev/next. No gradient disc - the red Deezer player keeps the row flat, and
 * the artwork carries the colour. Shuffle/repeat were removed on request
 * (2026-12-17) - playback order is set where playback starts.
 */
@Composable
private fun ControlsRow(
    connection: PlayerConnection,
    videoActive: Boolean,
    videoControl: VideoControl?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "playPress",
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val playing = if (videoActive && videoControl != null) videoControl.isPlaying else connection.isPlaying
        PressableIconButton(
            icon = SkipPreviousIcon,
            contentDescription = "Previous",
            tint = Color.White,
            onClick = onPrevious,
            iconSize = 30.dp,
            buttonSize = 48.dp,
        )
        Box(
            modifier = Modifier
                .size(68.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFFA855F7), Color(0xFF6D28D9))
                    )
                )
                .clickable(interactionSource = interaction, indication = LocalIndication.current) {
                    if (videoActive && videoControl != null) videoControl.togglePlay() else connection.togglePlay()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (playing) PauseIcon else Icons.Filled.PlayArrow,
                contentDescription = if (playing) "Pause" else "Play",
                tint = Color.White,
                modifier = Modifier.size(42.dp),
            )
        }
        PressableIconButton(
            icon = SkipNextIcon,
            contentDescription = "Next",
            tint = Color.White,
            onClick = onNext,
            iconSize = 30.dp,
            buttonSize = 48.dp,
        )
    }
}

/**
 * Velvet seek bar: a clean rounded track (no thumb) with a buffered segment and
 * the played part in the accent gradient. Tap or drag anywhere to seek; the UI
 * shows the target immediately instead of waiting for the next player poll.
 */
@Composable
private fun VelvetSeekBar(
    connection: PlayerConnection,
    videoActive: Boolean,
    videoControl: VideoControl?,
    onSeek: (Long) -> Unit,
) {
    val playback = if (videoActive && videoControl != null) {
        rememberVideoPlayback(videoControl)
    } else {
        rememberSmoothPlayback(connection)
    }
    val durationMs = playback.durationMs
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    // Optimistic target: keeps the bar at the seek position until the player
    // reports it landed, so the bar never snaps back after a tap.
    var pendingSeekMs by remember { mutableStateOf<Long?>(null) }

    // A target that never lands (unreachable stream region) stops being shown.
    LaunchedEffect(pendingSeekMs) {
        if (pendingSeekMs != null) {
            delay(2500)
            pendingSeekMs = null
        }
    }
    // Track changes make any old target meaningless.
    LaunchedEffect(durationMs) { pendingSeekMs = null }

    val pending = pendingSeekMs?.takeIf {
        kotlin.math.abs(playback.positionMs - it) >= 1000L
    }
    val shownMs = dragFraction?.let { (it * durationMs).toLong() }
        ?: pending
        ?: playback.positionMs
    val fraction = if (durationMs > 0) {
        (shownMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedFraction = if (durationMs > 0) {
        (playback.bufferedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    // Captured outside Canvas: theme colors are composable-only reads.
    val gradientColors = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
    )

    Column {
        Canvas(
            modifier = Modifier.fillMaxWidth().height(32.dp)
                // QA-32: adjustable slider semantics for TalkBack/keyboard users.
                .semantics(mergeDescendants = true) {
                    contentDescription = "Seek"
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = fraction,
                        range = 0f..1f,
                    )
                    setProgress { target ->
                        if (durationMs > 0 && target in 0f..1f) {
                            val seekMs = (target * durationMs).toLong()
                            pendingSeekMs = seekMs
                            onSeek(seekMs)
                            true
                        } else {
                            false
                        }
                    }
                }
                .pointerInput(durationMs) {
                    // Single unified handler: a tap seeks on release, a scrub moves
                    // the bar and seeks once on release.
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitPointerEvent(PointerEventPass.Initial)
                                .changes.firstOrNull { it.changedToDown() } ?: continue
                            var settled = (down.position.x / size.width).coerceIn(0f, 1f)
                            dragFraction = settled
                            down.consume()
                            var released = false
                            while (!released) {
                                val change = awaitPointerEvent(PointerEventPass.Initial)
                                    .changes.firstOrNull() ?: break
                                settled = (change.position.x / size.width).coerceIn(0f, 1f)
                                if (!change.pressed) {
                                    if (change.changedToUp() && durationMs > 0) {
                                        val seekMs = (settled * durationMs).toLong()
                                        pendingSeekMs = seekMs
                                        onSeek(seekMs)
                                    }
                                    dragFraction = null
                                    released = true
                                } else {
                                    dragFraction = settled
                                    change.consume()
                                }
                            }
                        }
                    }
                }
        ) {
            val y = size.height / 2f
            val startX = 6.dp.toPx()
            val endX = size.width - startX
            val x = startX + (endX - startX) * fraction
            // Slightly thicker while scrubbing: press feedback without a thumb.
            val stroke = if (dragFraction != null) 6.dp.toPx() else 4.dp.toPx()
            drawLine(
                color = Color.White.copy(alpha = 0.18f),
                start = Offset(startX, y),
                end = Offset(endX, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            if (bufferedFraction > 0f) {
                val bufferedX = startX + (endX - startX) * bufferedFraction
                drawLine(
                    color = Color.White.copy(alpha = 0.32f),
                    start = Offset(startX, y),
                    end = Offset(bufferedX, y),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            if (fraction > 0f) {
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = gradientColors,
                        startX = startX,
                        endX = endX,
                    ),
                    start = Offset(startX, y),
                    end = Offset(x, y),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            // While scrubbing or waiting for a seek, show where the bar is, not the live playhead.
            Text(
                formatTime(shownMs),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
            )
            Spacer(Modifier.weight(1f))
            Text(
                formatTime(durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
            )
        }
    }
}

/** Queue sheet: now-playing highlight, long-press drag reorder, remove, clear. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(connection: PlayerConnection, onDismiss: () -> Unit) {
    var confirmClear by remember { mutableStateOf(false) }
    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val itemHeightPx = with(LocalDensity.current) { 72.dp.toPx() }

    // QA-19: keep the current row fully visible when the sheet opens / changes.
    val listState = rememberLazyListState()
    LaunchedEffect(connection.currentIndex, connection.queueItems.size) {
        val current = connection.currentIndex
        if (current in connection.queueItems.indices) {
            listState.animateScrollToItem(current)
        }
    }

    fun finishDrag() {
        val from = draggingIndex ?: return
        val steps = (dragOffsetY / itemHeightPx).roundToInt()
        val target = (from + steps).coerceIn(0, (connection.queueItems.size - 1).coerceAtLeast(0))
        if (target != from) connection.moveInQueue(from, target)
        draggingIndex = null
        dragOffsetY = 0f
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Queue", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (connection.queueItems.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }) {
                        Text("Clear")
                    }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
            Spacer(Modifier.height(8.dp))

            if (connection.queueItems.isEmpty()) {
                EmptyState("Queue is empty.")
            } else {
                Text(
                    text = "Tap a song to play · Long-press and drag to reorder",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                val items = connection.queueItems
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                ) {
                    itemsIndexed(items, key = { index, item -> "${item.id}_$index" }) { index, item ->
                        val isCurrent = index == connection.currentIndex
                        val isDragging = draggingIndex == index
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp)
                                .zIndex(if (isDragging) 1f else 0f)
                                .offset { IntOffset(0, if (isDragging) dragOffsetY.roundToInt() else 0) }
                                .background(
                                    color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                    else Color.Transparent,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                // QA-07: tap a row to jump to that track and play it.
                                .semantics(mergeDescendants = true) {
                                    contentDescription = buildString {
                                        append(item.title.ifBlank { "Unknown title" })
                                        if (item.subtitle.isNotBlank()) append(" by ${item.subtitle}")
                                        if (isCurrent) append(", current track")
                                    }
                                }
                                .clickable {
                                    if (!isCurrent) {
                                        connection.seekToQueueIndex(index)
                                        onDismiss()
                                    }
                                }
                                .pointerInput(items) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { draggingIndex = index; dragOffsetY = 0f },
                                        onDragEnd = { finishDrag() },
                                        onDragCancel = { draggingIndex = null; dragOffsetY = 0f },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetY += dragAmount.y
                                        },
                                    )
                                }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.width(40.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    DragHandleIcon,
                                    contentDescription = "Drag to reorder",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            ArtworkImage(item.thumbnailUrl, 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title.ifBlank { "Unknown title" },
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.subtitle.isNotBlank()) {
                                    Text(
                                        text = item.subtitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            item.durationMs?.let { duration ->
                                Text(
                                    text = formatTime(duration),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 4.dp),
                                )
                            }
                            // QA-19: label only while actually playing (highlight always shows).
                            if (isCurrent && connection.isPlaying) {
                                Text(
                                    text = "Playing",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(end = 4.dp),
                                )
                            }
                            IconButton(onClick = { connection.removeFromQueue(index) }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Remove from queue")
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            title = "Clear the queue?",
            message = "Playback stops and every song in the queue is removed.",
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                connection.clearQueue()
                onDismiss()
            },
        )
    }
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).toInt()
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
