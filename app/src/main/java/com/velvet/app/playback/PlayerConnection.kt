package com.velvet.app.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.velvet.core.SongItem
import com.velvet.core.YouTube
import com.velvet.core.highResArtworkUrl
import com.velvet.core.pickRadioAdditions
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.Executor

/**
 * UI-facing connection to the MusicService media session (M3).
 * Holds snapshot state the Compose UI observes; the service owns the actual player.
 * Playback itself goes through the fake-uri resolver (see MusicService/StreamResolver).
 */
class PlayerConnection {
    var controller by mutableStateOf<MediaController?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var hasQueue by mutableStateOf(false)
        private set
    var currentTitle by mutableStateOf("")
        private set
    var currentArtist by mutableStateOf("")
        private set
    var currentArtworkUrl by mutableStateOf<String?>(null)
        private set
    var queueItems by mutableStateOf<List<SongItem>>(emptyList())
        private set
    var currentIndex by mutableStateOf(-1)
        private set
    var shuffleEnabled by mutableStateOf(false)
        private set
    var repeatMode by mutableStateOf(Player.REPEAT_MODE_OFF)
        private set
    /** Plain-English playback error for the UI, or null when healthy. Play retries after an error. */
    var playbackError by mutableStateOf<String?>(null)
        private set
    /** Where this queue came from ("Your mix", a playlist/album name, "For you"...). */
    var queueLabel by mutableStateOf<String?>(null)
        private set

    private var controllerFuture: ListenableFuture<MediaController>? = null

    /** App context kept for automatic reconnect and delayed play requests. */
    private var appContext: Context? = null
    private var connecting = false
    private var reconnectAttempts = 0
    private var reconnectRunnable: Runnable? = null

    /** A play request that arrived before the media controller was connected. */
    private data class PendingPlay(
        val items: List<SongItem>,
        val startIndex: Int,
        val startShuffled: Boolean,
        val label: String?,
        val station: (suspend () -> List<SongItem>)?,
    )
    private var pendingPlay: PendingPlay? = null

    /** MediaController disconnects (service stopped or restarted): reconnect, do not go dead. */
    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (released) return
            if (this@PlayerConnection.controller !== controller) return
            val future = controllerFuture
            this@PlayerConnection.controller = null
            controllerFuture = null
            connecting = false
            syncForNoController()
            runCatching { future?.let { MediaController.releaseFuture(it) } }
            scheduleReconnect()
        }
    }

    /** QA-05: invoked on every explicit play; the activity asks for the
     *  notification permission only here (first play), never at cold start. */
    var onFirstPlayRequest: (() -> Unit)? = null

    // Artist fill: some search rows (top-songs shelves) carry no artist segment.
    // Fetch the author from the player response once per such song and cache it.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val youTube: YouTube by lazy { YouTube() }
    private val artistCache = mutableMapOf<String, String>()
    private val artistFetchInFlight = mutableSetOf<String>()

    /** Set on release so a late connection callback cannot touch a cancelled future (crash fix). */
    @Volatile private var released = false

    /** Currently loaded song id (for now-playing row indicators, QA-33). */
    val currentSongId: String? get() = queueItems.getOrNull(currentIndex)?.id?.takeIf { it.isNotBlank() }

    /** One automatic retry per media item after a source error (QA-03). */
    private var errorRetriedForCurrentItem = false

    /** Last explicit seek (timeline scrub): target, origin, wall time. A seek
     *  that can't be served returns to [lastSeekOriginMs] instead of resetting. */
    private var lastSeekTargetMs: Long = 0L
    private var lastSeekOriginMs: Long = 0L
    private var lastSeekAtMs: Long = 0L

    /** Consecutive error-skips (InnerTune AutoSkipNextOnError pattern): capped
     *  so a queue of dead tracks stops with an error instead of skipping forever.
     *  Reset on natural track completion and on manual play/next/prev/seek jumps. */
    private var consecutiveErrorSkips = 0

    /** Song id whose radio queue was already fetched (one fetch per song, no hammering). */
    private var radioFetchedFor: String? = null

    /** Optional loader for a station (genre/mood page): autoplay stays inside it. */
    private var stationLoader: (suspend () -> List<SongItem>)? = null

    /** Cached songs of the current station; cleared when the station changes. */
    private var stationItems: List<SongItem> = emptyList()

    /** One end-of-queue recovery per stop; re-armed when playback starts again. */
    private var endRecoveryAttempted = false

    /**
     * Optional taste re-ranker for radio additions, set by the UI layer (which owns the
     * container). When absent, YouTube's automix order is used unchanged.
     */
    var radioRanker: (suspend (List<SongItem>) -> List<SongItem>)? = null

    /**
     * Radio / autoplay: when the queue nears its end, append more songs so music never
     * stops. A genre/mood station fills first (same genre), then YouTube's automix for
     * the current song as fallback. Deduped against everything already queued.
     */
    private fun maybeExtendQueue(force: Boolean = false, onAdded: ((Boolean) -> Unit)? = null) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        if (!force && c.currentMediaItemIndex < c.mediaItemCount - RADIO_PREFETCH_DISTANCE) return
        val currentId = c.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: return
        if (!force && radioFetchedFor == currentId) return
        radioFetchedFor = currentId
        scope.launch {
            try {
                val live = controller ?: return@launch
                // Snapshot of everything already in the queue, so autoplay never repeats a song
                // or adds another singer's copy of one that is already queued.
                val queuedItems = (0 until live.mediaItemCount).map { index ->
                    val item = live.getMediaItemAt(index)
                    val metadata = item.mediaMetadata
                    SongItem(
                        id = item.mediaId,
                        title = metadata.title?.toString().orEmpty(),
                        subtitle = metadata.artist?.toString().orEmpty(),
                    )
                }
                val seed = queuedItems.firstOrNull { it.id == currentId }
                var additions: List<SongItem> = emptyList()
                // Genre/mood station first: the next songs stay in the same genre.
                val loader = stationLoader
                if (loader != null) {
                    if (stationItems.isEmpty()) {
                        stationItems = runCatching { loader() }.getOrDefault(emptyList())
                            .filter { it.isPlayable }
                    }
                    additions = pickRadioAdditions(
                        seed = seed,
                        queued = queuedItems,
                        candidates = stationItems,
                        limit = RADIO_BATCH,
                        sameArtistFirst = 0,
                        maxPerArtist = Int.MAX_VALUE,
                    )
                }
                if (additions.isEmpty()) {
                    val radio = youTube.next(currentId)
                    // Velvet ranks the automix pool by local taste; automix only supplies candidates.
                    val ordered = radioRanker
                        ?.let { ranker -> runCatching { ranker(radio.items) }.getOrDefault(radio.items) }
                        ?: radio.items
                    // Spotify-style autoplay: the same singer first, then related artists; never a
                    // cover, karaoke or sped-up copy of a queued song.
                    additions = pickRadioAdditions(
                        seed = seed,
                        queued = queuedItems,
                        candidates = ordered,
                        limit = RADIO_BATCH,
                    )
                }
                if (additions.isNotEmpty()) {
                    android.util.Log.i("PlayerConnection", "Radio: appending ${additions.size} tracks for $currentId")
                    live.addMediaItems(additions.map { it.toMediaItem() })
                    onAdded?.invoke(true)
                } else {
                    radioFetchedFor = null
                    onAdded?.invoke(false)
                }
            } catch (e: Exception) {
                android.util.Log.w("PlayerConnection", "Radio fetch failed: ${e.message}")
                radioFetchedFor = null // allow a retry on the next transition
                onAdded?.invoke(false)
            }
        }
    }

    /**
     * The queue reached its last track. Fetch more songs (same station, else automix)
     * and keep playing instead of stopping - the old behaviour looked like a pause.
     */
    private fun recoverFromQueueEnd() {
        val c = controller ?: return
        if (c.mediaItemCount == 0 || endRecoveryAttempted) return
        endRecoveryAttempted = true
        val nextIndex = c.mediaItemCount
        maybeExtendQueue(force = true) { added ->
            val live = controller
            if (added && live != null && live.mediaItemCount > nextIndex) {
                live.seekTo(nextIndex, 0L)
                live.play()
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
            if (playing) endRecoveryAttempted = false
        }

        override fun onPlaybackStateChanged(state: Int) {
            // NOTE: intentionally NOT resetting errorRetriedForCurrentItem here.
            // READY fires during buffering between failed loads; resetting on
            // READY caused an infinite retry loop with the position frozen at
            // the seek target (every ~14s a fresh error+retry cycle).
            if (state == Player.STATE_READY) playbackError = null
            syncFrom(controller)
            if (state == Player.STATE_ENDED) recoverFromQueueEnd()
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val cause = generateSequence(error as Throwable?) { it.cause }
                .firstOrNull { it is IOException }
            android.util.Log.w(
                "PlayerConnection",
                "Playback error (retryDone=$errorRetriedForCurrentItem): ${error.message}",
            )
            val c = controller
            // Failed seek first: a recent forward seek that never landed means the target
            // is beyond the reachable stream region. Retrying at the same target is
            // pointless - return to where the user was and keep playing there (cached).
            if (c != null && c.mediaItemCount > 0 && isStuckSeek(c)) {
                val origin = lastSeekOriginMs
                android.util.Log.w(
                    "PlayerConnection",
                    "Seek to $lastSeekTargetMs failed; returning to $origin",
                )
                lastSeekTargetMs = 0L
                lastSeekAtMs = 0L
                playbackError = null
                errorRetriedForCurrentItem = false
                c.seekTo(origin)
                c.prepare()
                c.play()
                return
            }
            // QA-03: transparently retry once with a fresh resolve (prepare()
            // re-runs the resolver) before surfacing any error to the user.
            if (!errorRetriedForCurrentItem && c != null && c.mediaItemCount > 0) {
                errorRetriedForCurrentItem = true
                playbackError = null
                // Evict the cached URL first: preparing again with the same
                // rejected URL (skip/seek 403) would just fail identically.
                c.currentMediaItem?.localConfiguration?.uri?.toString()
                    ?.let { StreamResolver.evict(it) }
                c.prepare()
                c.play()
                return
            }
            // Sequential boundary death (no recent seek): skip to the next track
            // instead of stopping, capped so a dead queue can't skip forever.
            if (c != null && consecutiveErrorSkips < 3 && c.hasNextMediaItem()) {
                consecutiveErrorSkips++
                android.util.Log.w(
                    "PlayerConnection",
                    "Terminal error ($consecutiveErrorSkips/3); skipping to next track",
                )
                playbackError = null
                errorRetriedForCurrentItem = false
                c.seekToNextMediaItem()
                c.prepare()
                c.play()
                return
            }
            // Queue ended on a dead track: try to append more songs (station/radio)
            // and continue there instead of stopping on an error.
            if (c != null && c.mediaItemCount > 0 && !endRecoveryAttempted) {
                endRecoveryAttempted = true
                val nextIndex = c.mediaItemCount
                maybeExtendQueue(force = true) { added ->
                    val live = controller
                    if (added && live != null && live.mediaItemCount > nextIndex) {
                        errorRetriedForCurrentItem = false
                        consecutiveErrorSkips = 0
                        playbackError = null
                        live.seekTo(nextIndex, 0L)
                        live.prepare()
                        live.play()
                    }
                }
            }
            // QA-21: short canonical copy that fits the mini-player's 2 lines.
            playbackError = when {
                cause is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException ->
                    "Couldn't load this song. Tap Play to retry."
                cause?.message?.contains("available") == true ||
                    cause?.message?.contains("playable") == true ||
                    cause?.message?.contains("Couldn't load") == true ->
                    cause.message
                else -> "Couldn't load this song. Tap Play to retry."
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            errorRetriedForCurrentItem = false
            lastSeekTargetMs = 0L
            // Natural completion (not an error-skip SEEK) re-arms the skip budget.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) consecutiveErrorSkips = 0
            syncFrom(controller)
            maybeExtendQueue()
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            syncFrom(controller)
        }

        override fun onShuffleModeEnabledChanged(enabled: Boolean) {
            shuffleEnabled = enabled
        }

        override fun onRepeatModeChanged(mode: Int) {
            repeatMode = mode
        }
    }

    private fun syncFrom(c: MediaController?) {
        if (c == null) return
        hasQueue = c.mediaItemCount > 0
        isPlaying = c.isPlaying
        shuffleEnabled = c.shuffleModeEnabled
        repeatMode = c.repeatMode
        currentIndex = c.currentMediaItemIndex
        val metadata = c.currentMediaItem?.mediaMetadata
        currentTitle = metadata?.title?.toString().orEmpty()
        currentArtist = metadata?.artist?.toString().orEmpty()
        currentArtworkUrl = metadata?.artworkUri?.toString()
        val songId = c.currentMediaItem?.localConfiguration?.uri?.toString().orEmpty()
        if (currentArtist.isBlank() && songId.isNotBlank()) {
            val cached = artistCache[songId]
            if (cached != null) {
                currentArtist = cached
            } else {
                fetchArtist(songId)
            }
        }
        queueItems = (0 until c.mediaItemCount).map { index ->
            val item = c.getMediaItemAt(index)
            val itemMetadata = item.mediaMetadata
            val artistBrowseId = itemMetadata.extras?.getString(EXTRA_ARTIST_BROWSE_ID)
            val artistName = itemMetadata.extras?.getString(EXTRA_ARTIST_NAME)
            SongItem(
                id = item.localConfiguration?.uri?.toString().orEmpty(),
                title = itemMetadata.title?.toString().orEmpty(),
                subtitle = itemMetadata.artist?.toString().orEmpty(),
                thumbnailUrl = itemMetadata.artworkUri?.toString(),
                durationMs = itemMetadata.extras?.getLong(EXTRA_DURATION_MS, -1L)
                    ?.takeIf { it > 0 },
                artistRefs = if (!artistBrowseId.isNullOrBlank() && !artistName.isNullOrBlank()) {
                    listOf(com.velvet.core.ArtistRef(artistName, artistBrowseId))
                } else {
                    emptyList()
                },
            )
        }
    }

    /** Connect once (idempotent). Safe to call from Activity.onCreate. */
    fun connect(context: Context) {
        appContext = context.applicationContext
        if (controller?.isConnected == true) return
        if (connecting || controllerFuture != null) return
        released = false
        connectInternal()
    }

    /** Open a fresh MediaController connection. */
    private fun connectInternal() {
        if (released) return
        val context = appContext ?: return
        if (connecting || controller != null) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, MusicService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture = future
        val mainExecutor = Executor { command -> Handler(Looper.getMainLooper()).post(command) }
        future.addListener({
            connecting = false
            if (released) return@addListener
            val connected = try {
                future.get()
            } catch (e: Exception) {
                // Future was cancelled by release() during a fast activity destroy: ignore, do not crash.
                if (!released) {
                    android.util.Log.w("PlayerConnection", "Connect failed: ${e.message}")
                    if (controllerFuture === future) controllerFuture = null
                    scheduleReconnect()
                }
                return@addListener
            }
            if (released) {
                runCatching { MediaController.releaseFuture(future) }
                return@addListener
            }
            if (controllerFuture !== future) return@addListener
            reconnectAttempts = 0
            controller = connected.also {
                it.addListener(listener)
                syncFrom(it)
            }
            val pending = pendingPlay
            pendingPlay = null
            if (pending != null && connected.isConnected) {
                startPlay(connected, pending)
            }
        }, mainExecutor)
    }

    /** Retry the connection with a short backoff instead of staying dead until restart. */
    private fun scheduleReconnect() {
        if (released || reconnectRunnable != null) return
        val delayMs = minOf(5_000L, 300L shl reconnectAttempts.coerceAtMost(4))
        reconnectAttempts = (reconnectAttempts + 1).coerceAtMost(5)
        val runnable = Runnable {
            reconnectRunnable = null
            if (!released && controller?.isConnected != true) connectInternal()
        }
        reconnectRunnable = runnable
        Handler(Looper.getMainLooper()).postDelayed(runnable, delayMs)
    }

    /** Clear playback state shown in the UI while the controller is disconnected. */
    private fun syncForNoController() {
        hasQueue = false
        isPlaying = false
        queueItems = emptyList()
        currentIndex = -1
        currentTitle = ""
        currentArtist = ""
        currentArtworkUrl = null
    }

    /** Cached artist for [songId] fetched earlier at playback time, if any (QA-14). */
    fun cachedArtist(songId: String): String? = artistCache[songId]

    /**
     * Resolve (fetch + cache) the author for [songId] via the player response.
     * Used by list ViewModels to fill blank row artists (QA-14) and by the
     * now-playing sync above. Returns the cached value when already known.
     */
    suspend fun resolveArtist(songId: String): String? {
        artistCache[songId]?.let { return it }
        if (!artistFetchInFlight.add(songId)) return null
        return try {
            val author = runCatching { youTube.player(songId).author }.getOrNull()
                ?.replace(Regex("""\s*-\s*Topic$"""), "")?.trim()
            if (!author.isNullOrBlank()) {
                artistCache[songId] = author
                val nowId = controller?.currentMediaItem?.localConfiguration?.uri?.toString()
                if (nowId == songId) currentArtist = author
                author
            } else {
                null
            }
        } finally {
            artistFetchInFlight.remove(songId)
        }
    }

    private fun fetchArtist(songId: String) {
        scope.launch { resolveArtist(songId) }
    }

    fun release() {
        released = true
        scope.cancel()
        reconnectRunnable?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        reconnectRunnable = null
        pendingPlay = null
        connecting = false
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
    }

    /**
     * Play [items] starting at [startIndex]. Only playable rows (with a videoId) are queued.
     * QA-26: an explicit Play forces sequential order (shuffle off) unless
     * [startShuffled] is set by a dedicated Shuffle action. QA-30: logged with
     * caller stack so any spontaneous playback can be traced.
     */
    fun playItems(
        items: List<SongItem>,
        startIndex: Int,
        startShuffled: Boolean = false,
        label: String? = null,
        station: (suspend () -> List<SongItem>)? = null,
    ) {
        val playable = items.filter { it.isPlayable }
        val tapped = items.getOrNull(startIndex) ?: return
        val adjustedIndex = playable.indexOfFirst { it.id == tapped.id }
        if (adjustedIndex < 0) return
        val request = PendingPlay(playable, adjustedIndex, startShuffled, label, station)
        val c = controller
        if (c != null && c.isConnected) {
            startPlay(c, request)
            return
        }
        // The media service is still connecting (or reconnecting): keep the tap and run
        // it the moment the controller is ready, instead of silently dropping it.
        pendingPlay = request
        if (c != null) {
            controller = null
            controllerFuture?.let { runCatching { MediaController.releaseFuture(it) } }
            controllerFuture = null
            connecting = false
        }
        appContext?.let { connect(it) } ?: scheduleReconnect()
    }

    /** Replace the queue with [request] and start playing it. */
    private fun startPlay(c: MediaController, request: PendingPlay) {
        android.util.Log.i(
            "PlayerConnection",
            "playItems count=${request.items.size} start=${request.startIndex} " +
                "shuffled=${request.startShuffled} label=${request.label} from=" +
                Throwable().stackTrace.drop(1).take(4).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}" },
        )
        queueLabel = request.label
        playbackError = null
        errorRetriedForCurrentItem = false
        consecutiveErrorSkips = 0
        endRecoveryAttempted = false
        // A new queue starts its own autoplay: forget the old song's radio/station state.
        radioFetchedFor = null
        stationLoader = request.station
        stationItems = emptyList()
        c.setMediaItems(request.items.map { it.toMediaItem() }, request.startIndex, 0)
        c.setShuffleModeEnabled(request.startShuffled)
        onFirstPlayRequest?.invoke()
        c.prepare()
        c.play()
        // Seed the radio early when the tapped list is short, so playback never runs dry.
        maybeExtendQueue()
    }

    /**
     * Restore a queue saved before process death (A3): loads it paused at the saved
     * position. Never starts playback by itself - the user presses Play.
     */
    fun restoreQueue(saved: com.velvet.app.data.AppContainer.SavedQueue) {
        val c = controller ?: return
        if (c.mediaItemCount > 0) return
        val playable = saved.songs.filter { it.isPlayable }
        if (playable.isEmpty()) return
        queueLabel = saved.label
        radioFetchedFor = null
        stationLoader = null
        stationItems = emptyList()
        endRecoveryAttempted = false
        val index = saved.index.coerceIn(0, playable.size - 1)
        val position = saved.positionMs.coerceAtLeast(0L)
        c.setMediaItems(playable.map { it.toMediaItem() }, index, position)
        c.prepare()
        android.util.Log.i(
            "PlayerConnection",
            "Restored queue: ${playable.size} items, index=$index, pos=$position",
        )
    }

    /** Jump to a queue row and play it (QA-07: tap a queue row to play that track). */
    fun seekToQueueIndex(index: Int) {
        val c = controller ?: return
        android.util.Log.i("PlayerConnection", "seekToQueueIndex=$index current=${c.currentMediaItemIndex}")
        if (index !in 0 until c.mediaItemCount || index == c.currentMediaItemIndex) return
        errorRetriedForCurrentItem = false
        consecutiveErrorSkips = 0
        c.seekTo(index, 0L)
        c.play()
    }

    /** Insert [song] right after the current item (overflow menu: Play next). */
    fun playNext(song: SongItem) {
        if (!song.isPlayable) return
        controller?.addMediaItem(controller!!.currentMediaItemIndex + 1, song.toMediaItem())
    }

    /** Append [song] to the end of the queue (overflow menu: Add to queue). */
    fun addToQueue(song: SongItem) {
        if (!song.isPlayable) return
        controller?.addMediaItem(song.toMediaItem())
    }

    fun togglePlay() {
        val c = controller ?: return
        if (playbackError != null) {
            // Retry path: evict the cached URL, then re-prepare so the resolver
            // re-runs from scratch (the cached URL is what got rejected).
            playbackError = null
            errorRetriedForCurrentItem = false
            endRecoveryAttempted = false
            c.currentMediaItem?.localConfiguration?.uri?.toString()
                ?.let { StreamResolver.evict(it) }
            c.prepare()
            c.play()
        } else if (c.isPlaying) {
            c.pause()
        } else {
            c.play()
        }
    }

    fun next() {
        consecutiveErrorSkips = 0
        controller?.seekToNextMediaItem()
    }

    fun previous() {
        consecutiveErrorSkips = 0
        controller?.seekToPreviousMediaItem()
    }

    fun toggleShuffle() {
        val c = controller ?: return
        c.setShuffleModeEnabled(!c.shuffleModeEnabled)
    }

    /** Cycle repeat: off -> all -> one -> off. */
    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun removeFromQueue(index: Int) {
        controller?.removeMediaItem(index)
    }

    fun moveInQueue(fromIndex: Int, toIndex: Int) {
        controller?.moveMediaItem(fromIndex, toIndex)
    }

    fun clearQueue() {
        val c = controller ?: return
        // QA-30: logged with caller stack; regression check = no playItems/play
        // log lines after this within an idle minute.
        android.util.Log.i(
            "PlayerConnection",
            "clearQueue from=" +
                Throwable().stackTrace.drop(1).take(4).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}" },
        )
        playbackError = null
        errorRetriedForCurrentItem = false
        radioFetchedFor = null
        stationLoader = null
        stationItems = emptyList()
        c.stop()
        c.clearMediaItems()
        syncFrom(c)
    }
    /**
     * A recent forward seek that never landed: the target lies beyond the reachable
     * stream region (OTF-capped host). Used to return to the origin instead of
     * retrying at an unreachable target or restarting the song from 0.
     */
    private fun isStuckSeek(c: MediaController): Boolean {
        val target = lastSeekTargetMs
        if (target <= 0L) return false
        if (System.currentTimeMillis() - lastSeekAtMs > 30_000L) return false
        // Only forward jumps: restoring a backward seek would undo what the user asked for.
        if (target <= lastSeekOriginMs + 5_000L) return false
        // Still not past the target → the seek never landed.
        return c.currentPosition <= target + 1_000L
    }

    fun seekTo(positionMs: Long) {
        // Remember where we were: if this seek can't be served (target beyond the
        // reachable stream region), onPlayerError returns here and keeps playing.
        lastSeekOriginMs = positionMs()
        lastSeekTargetMs = positionMs
        lastSeekAtMs = System.currentTimeMillis()
        errorRetriedForCurrentItem = false
        controller?.seekTo(positionMs)
    }

    fun positionMs(): Long = controller?.currentPosition ?: 0L
    fun durationMs(): Long = controller?.duration?.takeIf { it > 0 } ?: 0L

    /** Buffered-ahead position, read live (it changes continuously, unlike the event-driven state). */
    fun bufferedPositionMs(): Long = controller?.bufferedPosition ?: 0L

    companion object {
        const val EXTRA_ARTIST_BROWSE_ID = "velvet_artist_browse_id"
        const val EXTRA_ARTIST_NAME = "velvet_artist_name"
        const val EXTRA_DURATION_MS = "velvet_duration_ms"

        /** Append radio tracks when this close to the end of the queue. */
        const val RADIO_PREFETCH_DISTANCE = 3

        /** Max radio tracks appended per fetch (deduped against the queue). */
        const val RADIO_BATCH = 25

        /** SongItem -> MediaItem with fake uri = songId (resolver intercepts), metadata for UI/notification. */
        fun SongItem.toMediaItem(): MediaItem = MediaItem.Builder()
            .setMediaId(id)
            .setCustomCacheKey(id)
            .setUri(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(displaySubtitle)
                    // Rows carry the smallest thumbnail; the notification/lock screen draw the
                    // artwork large, so request the sharp variant (ArtworkBitmapLoader falls
                    // back when a video has no maxresdefault).
                    .apply {
                        thumbnailUrl?.let { setArtworkUri(Uri.parse(highResArtworkUrl(it) ?: it)) }
                    }
                    .apply {
                        val ref = artistRefs.firstOrNull { !it.browseId.isNullOrBlank() }
                        val bundle = android.os.Bundle()
                        if (ref != null) {
                            bundle.putString(EXTRA_ARTIST_BROWSE_ID, ref.browseId)
                            bundle.putString(EXTRA_ARTIST_NAME, ref.name)
                        }
                        durationMs?.let { bundle.putLong(EXTRA_DURATION_MS, it) }
                        if (!bundle.isEmpty) setExtras(bundle)
                    }
                    .build()
            )
            .build()
    }
}
