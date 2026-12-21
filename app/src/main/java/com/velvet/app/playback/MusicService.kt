package com.velvet.app.playback

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.velvet.app.data.AppContainer
import com.velvet.app.data.VelvetDatabase
import com.velvet.app.data.ListeningSessionEntity
import com.velvet.app.data.PlayEventEntity
import com.velvet.core.SongItem
import com.velvet.core.completionPercent
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns ExoPlayer + the media session (M2 playback core).
 * Background playback and lock-screen/notification controls come from MediaLibraryService:
 * while playing, Android shows the media notification automatically.
 * Extractors: ProgressiveMediaSource's defaults already include Matroska (webm/opus)
 * and FragmentedMp4 (m4a) — see docs/features/player.md.
 * Note Media3 1.5.1 API: the session type is nested — MediaLibraryService.MediaLibrarySession.
 */
class MusicService : MediaLibraryService() {

    private var session: MediaLibraryService.MediaLibrarySession? = null
    private var player: ExoPlayer? = null
    private lateinit var container: AppContainer
    private val statsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Custom session command behind the notification heart button. */
    private val likeCommand = SessionCommand(ACTION_LIKE, Bundle.EMPTY)

    /** Liked song ids mirrored from Room, so the heart state needs no DB read on the main thread. */
    private var likedIds: Set<String> = emptySet()

    // Stats tracking: accumulate actual playing time per song, then persist a listening
    // session (>= 5 s, skips included) plus the legacy play event (>= 30 s, Library stats).
    private var statsSongId: String? = null
    private var statsTitle: String = ""
    private var statsSubtitle: String = ""
    private var statsThumbnail: String? = null
    private var statsArtistBrowseId: String? = null
    private var statsTrackDurationMs: Long = 0
    private var statsAccumulatedMs: Long = 0
    private var statsSegmentStartMs: Long? = null
    private var statsStartedAtMs: Long = 0
    private var statsHadError = false
    private var statsIsReplay = false
    private var lastFinishedSongId: String? = null
    private var lastFinishedAtMs: Long = 0
    // Play event logged while the song is still running (at 30 s listened), so Home and
    // Library history update straight away instead of only when the song ends.
    private var statsEventLogged: Boolean = false
    private var statsEventId: Long = 0L
    private var historyJob: Job? = null

    /** Set in onDestroy: the final session write must outlive the cancelled stats scope. */
    private var destroying = false

    override fun onCreate() {
        super.onCreate()
        container = AppContainer.get(applicationContext)
        val resolver = StreamResolver(
            qualityProvider = { container.audioQuality() },
        )
        // Persistent chunk cache in front of the network resolver: downloaded
        // regions (the seek bar's white buffered segment) survive seeks, track
        // changes and restarts instead of being re-fetched (and re-failing at
        // segment boundaries) every time.
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(PlayerCacheHolder.get(this))
            // A5: downloaded songs are served from disk (offline) ahead of any streaming.
            .setUpstreamDataSourceFactory(
                ResolvingDataSourceFactory(this, resolver) { songId ->
                    container.downloader.localSource(songId)
                }
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Bigger AudioTrack buffer (750ms of audio): the default (~250ms) pops when the
        // renderer thread is delayed (GC, disk cache writes, network windows), heard as
        // rhythmic crackle. Latency cost is irrelevant for music.
        val bufferSizeProvider = DefaultAudioSink.AudioTrackBufferSizeProvider {
                minBufferSize, pcmFrameSize, sampleRate, _, _, bufferSizeIncrement, _ ->
            val target = maxOf(minBufferSize.toLong(), pcmFrameSize.toLong() * sampleRate * 3L / 4L)
            if (bufferSizeIncrement > 0) {
                (((target + bufferSizeIncrement - 1) / bufferSizeIncrement) * bufferSizeIncrement).toInt()
            } else {
                target.toInt()
            }
        }
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioTrackBufferSizeProvider(bufferSizeProvider)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
        }
        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(cacheDataSourceFactory))
            .setRenderersFactory(renderersFactory)
            .build()
        exoPlayer.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true, // handle audio focus (pause on calls/other apps)
        )
        exoPlayer.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // UI shows its own message via controller listener; log the cause here for logcat.
                Log.e(TAG, "Playback error: ${error.errorCodeName}: ${error.message}", error.cause)
            }
        })
        exoPlayer.addListener(statsListener())
        player = exoPlayer
        val callback = object : MediaLibraryService.MediaLibrarySession.Callback {
            /** Keep the defaults (transport + library browsing) and expose the like command. */
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): MediaSession.ConnectionResult =
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(
                        MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                            .buildUpon()
                            .add(likeCommand)
                            .build()
                    )
                    .build()

            /** Notification heart tap: toggle the like for the track being played. */
            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle,
            ): ListenableFuture<SessionResult> {
                if (customCommand.customAction == ACTION_LIKE) {
                    toggleLikeCurrentSong()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }
        }
        session = MediaLibraryService.MediaLibrarySession.Builder(this, exoPlayer, callback)
            // Notification/lock-screen artwork: sharpened urls from PlayerConnection, with a
            // known-good fallback when the requested variant does not exist.
            .setBitmapLoader(CacheBitmapLoader(ArtworkBitmapLoader(DataSourceBitmapLoader(this))))
            .build()
        // Heart state follows the likes table (changed here or anywhere in the UI).
        statsScope.launch {
            container.likeDao.observeLikedIds()
                .catch { }
                .collect { ids ->
                    likedIds = ids.toSet()
                    withContext(Dispatchers.Main) { updateLikeButton() }
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibraryService.MediaLibrarySession? = session

    /**
     * Swiping the app out of Recents stops playback by default (Settings has a
     * "Keep playing after closing the app" toggle). The persisted queue snapshot
     * stays, so the next launch restores the queue paused instead of auto-playing.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        statsScope.launch {
            val keepPlaying = runCatching { container.keepPlayingAfterClose() }.getOrDefault(false)
            if (!keepPlaying) {
                withContext(Dispatchers.Main) {
                    player?.let {
                        it.pause()
                        it.stop()
                    }
                    stopSelf()
                }
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun statsListener() = object : androidx.media3.common.Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            if (playing) {
                statsSegmentStartMs = System.currentTimeMillis()
                scheduleHistoryCheck()
            } else {
                accumulateSegment()
            }
        }

        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            // Playlist edits around the current item (radio append, reorder) can re-emit
            // the same item: that is not a new listening session.
            val newId = mediaItem?.localConfiguration?.uri?.toString()
            if (reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                newId != null && newId == statsSongId
            ) return
            finishCurrentSong(reason)
            beginSession(mediaItem, reason)
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == androidx.media3.common.Player.STATE_READY) {
                // Capture the real duration while this item is still current.
                player?.duration?.takeIf { it > 0 && it != androidx.media3.common.C.TIME_UNSET }
                    ?.let { statsTrackDurationMs = it }
            }
            if (state == androidx.media3.common.Player.STATE_ENDED) finishCurrentSong(null)
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            // An auto-skip after an error is not a user skip: never a negative taste signal.
            statsHadError = true
        }
    }

    /** Start tracking the item that just became current. */
    private fun beginSession(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
        if (mediaItem == null) {
            statsSongId = null
            return
        }
        val metadata = mediaItem.mediaMetadata
        statsSongId = mediaItem.requestMetadata.mediaUri?.toString()
            ?: mediaItem.localConfiguration?.uri?.toString()
        statsTitle = metadata.title?.toString().orEmpty()
        statsSubtitle = metadata.artist?.toString().orEmpty()
        statsThumbnail = metadata.artworkUri?.toString()
        statsArtistBrowseId = metadata.extras?.getString(PlayerConnection.EXTRA_ARTIST_BROWSE_ID)
        statsTrackDurationMs = metadata.extras?.getLong(PlayerConnection.EXTRA_DURATION_MS, 0L) ?: 0L
        statsAccumulatedMs = 0
        statsStartedAtMs = System.currentTimeMillis()
        statsHadError = false
        statsIsReplay = reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT ||
            (statsSongId != null && statsSongId == lastFinishedSongId &&
                statsStartedAtMs - lastFinishedAtMs < 30 * 60_000L)
        statsSegmentStartMs = if (player?.isPlaying == true) System.currentTimeMillis() else null
        statsEventLogged = false
        statsEventId = 0L
        historyJob?.cancel()
        if (statsSegmentStartMs != null) scheduleHistoryCheck()
        updateLikeButton()
    }

    private fun accumulateSegment() {
        val start = statsSegmentStartMs ?: return
        statsAccumulatedMs += System.currentTimeMillis() - start
        statsSegmentStartMs = null
    }

    /** Listening time of the current song so far, including the running play segment. */
    private fun currentListenMs(now: Long = System.currentTimeMillis()): Long =
        statsAccumulatedMs + (statsSegmentStartMs?.let { now - it } ?: 0L)

    /**
     * Wait until the current song reaches 30 s of listening, then log its play event
     * immediately so Home's Jump back in and Library history update without waiting for
     * the song to end. The finish path only fills in the final duration afterwards.
     */
    private fun scheduleHistoryCheck() {
        if (statsEventLogged || statsSongId == null) return
        if (historyJob?.isActive == true) return
        historyJob = statsScope.launch {
            while (true) {
                val elapsed = withContext(Dispatchers.Main) { currentListenMs() }
                if (elapsed >= 30_000L) {
                    withContext(Dispatchers.Main) { logRunningHistory() }
                    return@launch
                }
                delay(minOf(30_000L - elapsed, 1_000L))
            }
        }
    }

    /** Main thread: snapshot the running song and write its play event. */
    private fun logRunningHistory() {
        if (statsEventLogged) return
        val songId = statsSongId ?: return
        val total = currentListenMs()
        if (total < 30_000L) return
        statsEventLogged = true
        val event = PlayEventEntity(
            songId = songId,
            title = statsTitle,
            subtitle = statsSubtitle,
            thumbnailUrl = statsThumbnail,
            playedAtMs = System.currentTimeMillis(),
            durationMs = total,
        )
        val trackDuration = statsTrackDurationMs
        statsScope.launch {
            val db = VelvetDatabase.get(applicationContext)
            val id = runCatching { db.playEventDao().insert(event) }.getOrNull() ?: return@launch
            if (statsSongId == songId) statsEventId = id
            runCatching {
                db.songDao().upsert(
                    com.velvet.app.data.SongEntity(
                        songId = songId,
                        title = event.title,
                        artistName = event.subtitle,
                        thumbnailUrl = event.thumbnailUrl,
                        durationMs = trackDuration.takeIf { it > 0 },
                        updatedAtMs = System.currentTimeMillis(),
                    )
                )
            }
            Log.i(TAG, "Logged play event at 30s: $songId (${total}ms)")
        }
    }

    /**
     * Persist the session that just ended (if anything was heard) and keep the legacy
     * >= 30 s play event for Library stats. [transitionReason] is the Media3 reason when
     * called from a media-item transition, null when playback ended or the service is
     * being destroyed. The reason is what separates a natural end from a skip, a queue
     * edit, a repeat (replay) and an error auto-skip.
     */
    private fun finishCurrentSong(transitionReason: Int?) {
        accumulateSegment()
        val songId = statsSongId ?: run {
            statsAccumulatedMs = 0
            return
        }
        val total = statsAccumulatedMs
        val endedAt = System.currentTimeMillis()
        // Snapshot NOW: the coroutine below runs later, after the next track's
        // transition may already have overwritten these fields.
        val title = statsTitle
        val subtitle = statsSubtitle
        val thumbnail = statsThumbnail
        val artistBrowseId = statsArtistBrowseId
        val trackDuration = statsTrackDurationMs
        val hadError = statsHadError
        val isReplay = statsIsReplay
        val alreadyLogged = statsEventLogged
        val runningEventId = statsEventId
        // Reset immediately: a second callback (STATE_ENDED then transition) must not double-log.
        statsSongId = null
        statsAccumulatedMs = 0
        statsSegmentStartMs = null
        statsEventLogged = false
        statsEventId = 0L
        historyJob?.cancel()
        if (total < 5_000L) return
        lastFinishedSongId = songId
        lastFinishedAtMs = endedAt
        val endReason = when {
            hadError -> "ERROR"
            player?.playbackState == androidx.media3.common.Player.STATE_ENDED -> "COMPLETED"
            transitionReason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "COMPLETED"
            transitionReason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "COMPLETED"
            transitionReason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> "QUEUE_CHANGED"
            transitionReason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "SKIPPED"
            else -> "STOPPED"
        }
        val session = ListeningSessionEntity(
            songId = songId,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnail,
            artistBrowseId = artistBrowseId,
            startedAtMs = statsStartedAtMs.takeIf { it > 0 } ?: endedAt,
            endedAtMs = endedAt,
            listenedMs = total,
            trackDurationMs = trackDuration,
            completionPct = completionPercent(total, trackDuration),
            endReason = endReason,
            source = "QUEUE",
            isReplay = isReplay,
        )
        val event = if (total >= 30_000L && !alreadyLogged) PlayEventEntity(
            songId = songId,
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnail,
            playedAtMs = endedAt,
            durationMs = total,
        ) else null
        val db = VelvetDatabase.get(applicationContext)
        // The final write on destroy must survive statsScope.cancel().
        val scope = if (destroying) CoroutineScope(Dispatchers.IO) else statsScope
        scope.launch {
            runCatching { db.listeningSessionDao().insert(session) }
                .onFailure { Log.w(TAG, "Listening session insert failed: ${it.message}") }
            if (alreadyLogged && runningEventId > 0L) {
                // The play event was logged at 30 s: finish it with the real duration.
                runCatching { db.playEventDao().updateFinished(runningEventId, total, endedAt) }
            }
            if (event != null) {
                runCatching { db.playEventDao().insert(event) }
                // A2: catalogue the played song so likes/playlists can reference it (FK target).
                runCatching {
                    db.songDao().upsert(
                        com.velvet.app.data.SongEntity(
                            songId = songId,
                            title = title,
                            artistName = subtitle,
                            thumbnailUrl = thumbnail,
                            durationMs = trackDuration.takeIf { it > 0 },
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    )
                }
                Log.i(TAG, "Logged play event: $songId (${total}ms)")
            }
            // The persistent mirror must include the last session of a dying service.
            if (destroying) runCatching { container.persistence.flushNow() }
        }
    }

    /** Refresh the notification heart: filled when the current track is liked. */
    private fun updateLikeButton() {
        val s = session ?: return
        val songId = s.player.currentMediaItem?.mediaId ?: return
        val liked = songId in likedIds
        s.setMediaButtonPreferences(
            listOf(
                CommandButton.Builder(
                    if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
                )
                    .setSessionCommand(likeCommand)
                    .setDisplayName(if (liked) "Unlike" else "Like")
                    .build()
            )
        )
    }

    /** Toggle the like for the current track (notification action); catalogues it first. */
    private fun toggleLikeCurrentSong() {
        val item = session?.player?.currentMediaItem ?: return
        val metadata = item.mediaMetadata
        val songId = item.mediaId.takeIf { it.isNotBlank() }
            ?: item.localConfiguration?.uri?.toString().orEmpty()
        if (songId.isBlank()) return
        val song = SongItem(
            id = songId,
            title = metadata.title?.toString().orEmpty(),
            subtitle = metadata.artist?.toString().orEmpty(),
            thumbnailUrl = metadata.artworkUri?.toString(),
            durationMs = metadata.extras?.getLong(PlayerConnection.EXTRA_DURATION_MS, -1L)
                ?.takeIf { it > 0 },
        )
        val currentlyLiked = songId in likedIds
        statsScope.launch {
            runCatching { container.libraryRepository.toggleLike(song, currentlyLiked) }
                .onFailure { Log.w(TAG, "Notification like toggle failed: ${it.message}") }
        }
    }

    override fun onDestroy() {
        destroying = true
        // Close any in-flight listening session before the stats scope is cancelled.
        finishCurrentSong(null)
        statsScope.cancel()
        session?.run { release() }
        player?.release()
        PlayerCacheHolder.release()
        session = null
        player = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MusicService"

        /** Action of the custom session command used by the notification heart button. */
        const val ACTION_LIKE = "com.velvet.app.action.LIKE"
    }
}
