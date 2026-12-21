package com.velvet.app.ui.player

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.velvet.app.playback.ResolvedVideo
import com.velvet.app.playback.ResolvingDataSourceFactory
import com.velvet.app.playback.StreamResolver
import kotlinx.coroutines.delay

/**
 * Live state of the in-player video. While the video panel is open, the transport row
 * and the seek bar read from this instead of the audio player, so the same controls
 * play, pause and seek the video.
 */
class VideoControl {
    var isPlaying by mutableStateOf(false)
    /** What the player will do as soon as it can: survives buffering, drives the next song. */
    var playWhenReady by mutableStateOf(false)
    var buffering by mutableStateOf(true)
    var durationMs by mutableStateOf(0L)
    var bufferedMs by mutableStateOf(0L)
    var error by mutableStateOf<String?>(null)

    internal var positionProvider: () -> Long = { 0L }
    internal var toggleAction: () -> Unit = {}
    internal var seekAction: (Long) -> Unit = {}

    fun positionMs(): Long = positionProvider()
    fun togglePlay() = toggleAction()
    fun seekTo(ms: Long) = seekAction(ms)
}

/**
 * The song's video, shown in the artwork area while the song plays: the YouTube video
 * track is merged with the best audio track (both resolved from the same player response)
 * and drawn in an ExoPlayer surface without its own controls - the Now Playing transport
 * and seek bar stay in charge.
 *
 * The audio-only player is paused by the caller while this panel is open. When the panel
 * leaves composition (Song/Lyrics pill, player closed, or another song) it reports the
 * video position back so audio playback continues from the same spot.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun SongVideoPanel(
    songId: String,
    startPositionMs: Long,
    playWhenReady: Boolean,
    resolver: StreamResolver?,
    control: VideoControl,
    /** Called whenever the panel leaves composition: (songId, video position, should audio resume). */
    onRestoreAudio: (String, Long, Boolean) -> Unit,
    onEnded: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnRestore by rememberUpdatedState(onRestoreAudio)
    val currentOnEnded by rememberUpdatedState(onEnded)
    var streams by remember(songId) { mutableStateOf<ResolvedVideo?>(null) }
    var failed by remember(songId) { mutableStateOf(false) }

    LaunchedEffect(songId, resolver) {
        streams = null
        failed = false
        if (resolver == null) {
            failed = true
            return@LaunchedEffect
        }
        val resolved = runCatching { resolver.resolveVideo(songId) }.getOrNull()
        if (resolved == null) failed = true else streams = resolved
    }

    val player = remember(songId, streams) {
        streams?.let { s ->
            val factory = ResolvingDataSourceFactory(context.applicationContext, resolver ?: StreamResolver())
            val videoSource = ProgressiveMediaSource.Factory(factory)
                .createMediaSource(MediaItem.fromUri(s.videoUrl))
            val audioSource = ProgressiveMediaSource.Factory(factory)
                .createMediaSource(MediaItem.fromUri(s.audioUrl))
            // clipDurations = true: audio and video tracks of one video can differ by a few
            // milliseconds; clipping to the shorter one keeps the merge valid.
            val merged = MergingMediaSource(false, true, videoSource, audioSource)
            ExoPlayer.Builder(context.applicationContext).build().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                )
                setMediaSource(merged, startPositionMs.coerceAtLeast(0L))
                this.playWhenReady = playWhenReady
                prepare()
            }
        }
    }

    DisposableEffect(player, songId) {
        if (player == null) return@DisposableEffect onDispose {}
        control.isPlaying = player.isPlaying
        control.playWhenReady = player.playWhenReady
        control.buffering = true
        control.durationMs = 0L
        control.bufferedMs = 0L
        control.error = null
        control.positionProvider = { player.currentPosition.coerceAtLeast(0L) }
        control.toggleAction = { if (player.isPlaying) player.pause() else player.play() }
        control.seekAction = { ms -> player.seekTo(ms.coerceAtLeast(0L)) }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                control.isPlaying = isPlaying
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                control.playWhenReady = playWhenReady
            }

            override fun onPlaybackStateChanged(state: Int) {
                control.buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    control.error = null
                    if (player.duration > 0) control.durationMs = player.duration
                }
                if (state == Player.STATE_ENDED) currentOnEnded()
            }

            override fun onPlayerError(error: PlaybackException) {
                control.buffering = false
                control.isPlaying = false
                control.error = "Video isn't available for this song."
            }
        }
        player.addListener(listener)
        onDispose {
            val position = player.currentPosition
            val resume = player.playWhenReady && player.playbackState != Player.STATE_ENDED
            player.removeListener(listener)
            control.positionProvider = { 0L }
            control.toggleAction = {}
            control.seekAction = {}
            control.isPlaying = false
            control.buffering = false
            player.release()
            currentOnRestore(songId, position, resume)
        }
    }

    // Buffered segment + duration for the seek bar (position is read live by the bar).
    LaunchedEffect(player) {
        if (player == null) return@LaunchedEffect
        while (true) {
            delay(300)
            if (player.duration > 0) control.durationMs = player.duration
            control.bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        when {
            failed -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(24.dp),
            ) {
                Text(
                    text = "Video isn't available for this song.",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onClose) {
                    Text("Back to song", color = MaterialTheme.colorScheme.primary)
                }
            }

            player == null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Loading video...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.7f),
                )
            }

            else -> {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                            this.player = player
                        }
                    },
                    update = { view -> view.player = player },
                    modifier = Modifier.fillMaxSize(),
                )
                val error = control.error
                if (error != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.75f)).padding(24.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    ) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onClose) {
                            Text("Back to song", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                } else if (control.buffering) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                }
            }
        }
    }
}

/**
 * Smooth playback snapshot for the video panel: position/duration/buffered at frame rate
 * while the video plays, slow ticks while paused (same contract as rememberSmoothPlayback).
 */
@Composable
internal fun rememberVideoPlayback(control: VideoControl): SmoothPlayback {
    var state by remember { mutableStateOf(SmoothPlayback()) }
    LaunchedEffect(control) {
        var polledAt = SystemClock.elapsedRealtime()
        while (true) {
            if (control.isPlaying) withFrameNanos { } else delay(250)
            val now = SystemClock.elapsedRealtime()
            if (now - polledAt >= 200) polledAt = now
            val duration = control.durationMs
            val position = control.positionMs().let { if (duration > 0) it.coerceIn(0L, duration) else it }
            state = SmoothPlayback(
                positionMs = position,
                durationMs = duration,
                bufferedMs = control.bufferedMs,
                isPlaying = control.isPlaying,
            )
        }
    }
    return state
}
