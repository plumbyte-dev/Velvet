package com.velvet.app.playback

import android.content.Context
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Persistent on-disk chunk cache for streamed songs (InnerTune-style).
 *
 * ExoPlayer's in-memory buffer (the white "loaded" segment on the seek bar) is
 * lost on seek/track-change/restart. This SimpleCache sits between ExoPlayer
 * and the network: every downloaded chunk is written to disk keyed by song id,
 * so replays and seeks into previously heard regions are served locally —
 * no re-download, no segment-boundary failures, and it survives app restarts.
 * LRU-evicts at [MAX_BYTES]; Settings > Clear cache evicts everything.
 */
object PlayerCacheHolder {

    private const val MAX_BYTES = 150 * 1024 * 1024L

    /**
     * Cache directory name. Bumped whenever the streaming pipeline changes in a way that
     * makes older chunks untrustworthy: v2 after the OTF/`sq=0` fix (old chunks could hold
     * wrong bytes from the segmented-stream retry), which decoded as noise on replay;
     * v3 after the stream resolver started falling back between formats/personas.
     */
    private const val DIR_NAME = "player_cache_v3"
    private val LEGACY_DIR_NAMES = listOf("player_cache", "player_cache_v2")

    @Volatile
    private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache = synchronized(this) {
        cache ?: run {
            // One-time cleanup of the previous cache generations (wrong bytes, see DIR_NAME).
            LEGACY_DIR_NAMES.forEach { name ->
                runCatching { File(context.cacheDir, name).deleteRecursively() }
            }
            SimpleCache(
                File(context.cacheDir, DIR_NAME),
                LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            ).also { cache = it }
        }
    }

    /** Settings > Clear cache: drop all cached chunks (instance stays usable). */
    fun evictAll() {
        synchronized(this) {
            val c = cache ?: return
            runCatching { c.keys.toList().forEach { c.removeResource(it) } }
        }
    }

    fun release() {
        synchronized(this) {
            runCatching { cache?.release() }
            cache = null
        }
    }
}
