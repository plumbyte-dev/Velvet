package com.velvet.app.ui.player

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.velvet.app.playback.PlayerConnection
import kotlinx.coroutines.delay

/** Playback timing snapshot, interpolated between controller polls. */
internal data class SmoothPlayback(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val isPlaying: Boolean = false,
)

/**
 * Playback position/duration/buffered at frame rate.
 *
 * Polls the controller every 250 ms and interpolates with the wall clock in
 * between, so the seek bar moves every frame without a binder call per frame.
 * Jumps (seeks, skips) are corrected by the next poll. Keep this scope small
 * (e.g. inside the seek bar): it recomposes its reader every frame while playing.
 */
@Composable
internal fun rememberSmoothPlayback(connection: PlayerConnection): SmoothPlayback {
    var state by remember {
        mutableStateOf(
            SmoothPlayback(
                positionMs = connection.positionMs(),
                durationMs = connection.durationMs(),
                bufferedMs = connection.bufferedPositionMs(),
                isPlaying = connection.isPlaying,
            )
        )
    }
    LaunchedEffect(connection.controller) {
        var base = connection.positionMs()
        var duration = connection.durationMs()
        var buffered = connection.bufferedPositionMs()
        var playing = connection.isPlaying
        var polledAt = SystemClock.elapsedRealtime()
        while (true) {
            // Frames while playing (smooth movement); a slow tick while paused,
            // so a paused player doesn't wake the choreographer every frame.
            if (playing) withFrameNanos { } else delay(250)
            val now = SystemClock.elapsedRealtime()
            if (now - polledAt >= 250) {
                base = connection.positionMs()
                duration = connection.durationMs()
                buffered = connection.bufferedPositionMs()
                playing = connection.isPlaying
                polledAt = now
            }
            val estimate = if (playing) base + (now - polledAt) else base
            state = SmoothPlayback(
                positionMs = if (duration > 0) estimate.coerceIn(0L, duration) else estimate,
                durationMs = duration,
                bufferedMs = buffered,
                isPlaying = playing,
            )
        }
    }
    return state
}
