package com.velvet.app.data.persistence

import androidx.room.InvalidationTracker
import androidx.room.RoomDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Decides WHEN the persistent mirror is refreshed: a debounced snapshot after
 * any write to a user-owned table, plus explicit flushes on app background and
 * service shutdown. The actual copy is [RoomSnapshotter]'s job.
 *
 * Snapshots are serialized by a mutex and run on IO - they never block
 * playback or the UI.
 */
class PersistenceCoordinator(
    private val snapshotter: RoomSnapshotter,
    private val currentDatabaseVersion: Int,
    private val preferencesExport: suspend () -> String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private val mutex = Mutex()

    @Volatile private var database: RoomDatabase? = null

    @Volatile private var attached = false

    /** Start observing [database]. Idempotent; the DB is already open when called. */
    fun attach(database: RoomDatabase) {
        if (attached) return
        attached = true
        this.database = database
        database.invalidationTracker.addObserver(
            object : InvalidationTracker.Observer(MIRRORED_TABLES) {
                override fun onInvalidated(tables: Set<String>) {
                    requestSnapshot()
                }
            }
        )
        scope.launch {
            for (ignored in trigger) {
                delay(DEBOUNCE_MS)
                flushNow()
            }
        }
    }

    /** Ask for a snapshot soon (debounced). */
    fun requestSnapshot() {
        trigger.trySend(Unit)
    }

    /** Flush as soon as possible (app backgrounded, service shutting down). */
    fun requestImmediateFlush() {
        scope.launch { flushNow() }
    }

    /**
     * Mirror the database and the allow-listed preferences right now.
     * Returns true when a snapshot was written.
     */
    suspend fun flushNow(): Boolean {
        val db = database ?: return false
        return mutex.withLock {
            val preferencesJson = runCatching { preferencesExport() }.getOrNull()
            snapshotter.snapshot(db, currentDatabaseVersion, preferencesJson) ==
                SnapshotResult.SUCCESS
        }
    }

    fun close() {
        scope.cancel()
    }

    companion object {
        private const val DEBOUNCE_MS = 5_000L

        /** Every table holding user-owned data that must survive an uninstall. */
        val MIRRORED_TABLES = arrayOf(
            "play_events", "songs", "artists", "albums", "playlists", "playlist_songs",
            "likes", "follows", "downloads", "listening_sessions",
            "recommendation_impressions", "liked_albums",
        )
    }
}
