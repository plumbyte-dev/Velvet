package com.velvet.app.playback

import com.velvet.core.AudioFormat
import com.velvet.core.AudioQuality
import com.velvet.core.YouTube
import com.velvet.core.pickAudioFormat
import kotlinx.coroutines.runBlocking
import java.io.IOException

/** A resolved, playable audio stream for a songId (+ the persona that served it, for diagnostics). */
data class ResolvedStream(val format: AudioFormat, val clientName: String? = null)

/**
 * Just-in-time stream resolving (M2/M5):
 * shared in-memory URL cache (absolute expiry) -> [YouTube.player] cascade -> [pickAudioFormat]
 * using the saved audio-quality preference -> cache.
 * The caches live in the companion object so Settings "Clear cache" can evict them
 * from the UI process side (same process as the service in v1).
 * Thread-safe enough for ExoPlayer's single loader thread + occasional reuse.
 */
class StreamResolver(
    private val youTube: YouTube = YouTube(),
    private val qualityProvider: suspend () -> AudioQuality = { AudioQuality.AUTO },
) {
    private data class CachedUrl(
        val url: String,
        val expiresAtMs: Long,
        val itag: Int,
        val contentLength: Long?,
        val clientName: String?,
    )

    /** Resolve [songId] to a playable format or throw [IOException] with a plain-English reason. */
    suspend fun resolve(songId: String): ResolvedStream {
        val now = System.currentTimeMillis()
        urlCache[songId]?.let { cached ->
            if (now < cached.expiresAtMs) {
                return ResolvedStream(
                    AudioFormat(cached.itag, "audio/webm", 0, cached.url, contentLength = cached.contentLength),
                    cached.clientName,
                )
            }
            urlCache.remove(songId) // expired - refetch (absolute-expiry check, per spec)
        }
        val player = youTube.player(songId)
        if (!player.isPlayable) {
            val why = player.reason ?: player.status ?: "unknown error"
            throw IOException("This song isn't available right now ($why). Try again or pick another song.")
        }
        val format = pickAudioFormat(player.audioFormats, preferredItag[songId], qualityProvider())
            ?: throw IOException("No playable audio stream for this song.")
        preferredItag[songId] = format.itag
        val expiresAt = player.absoluteExpiryMs(now) ?: (now + 5 * 60 * 1000L)
        urlCache[songId] = CachedUrl(format.url!!, expiresAt, format.itag, format.contentLength, player.clientName)
        return ResolvedStream(format, player.clientName)
    }

    /** Blocking bridge for ExoPlayer's loader thread (DataSource.open is synchronous). */
    fun resolveStreamBlocking(songId: String): ResolvedStream = try {
        runBlocking { resolve(songId) }
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        throw IOException(e.message ?: "Couldn't load this song. Check your connection and try again.", e)
    }

    companion object {
        private val urlCache = mutableMapOf<String, CachedUrl>()
        private val preferredItag = mutableMapOf<String, Int>()

        /** Drop one song's cached URL (used by the 403 retry path in ResolvingDataSource). */
        fun evict(songId: String) {
            urlCache.remove(songId)
        }

        /** Clear all cached stream URLs and preferred formats (Settings: Clear cache). */
        fun clearCaches() {
            urlCache.clear()
            preferredItag.clear()
        }
    }
}
