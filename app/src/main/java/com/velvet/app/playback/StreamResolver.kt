package com.velvet.app.playback

import com.velvet.core.AudioFormat
import com.velvet.core.AudioQuality
import com.velvet.core.VideoFormat
import com.velvet.core.YouTube
import com.velvet.core.pickAudioFormat
import com.velvet.core.pickVideoFormat
import kotlinx.coroutines.runBlocking
import java.io.IOException

/** A resolved, playable audio stream for a songId (+ the persona that served it, for diagnostics). */
data class ResolvedStream(val format: AudioFormat, val clientName: String? = null)

/** Audio + video tracks for the in-player video view (both are direct, seekable urls). */
data class ResolvedVideo(
    val audioUrl: String,
    val audioItag: Int,
    val videoUrl: String,
    val videoItag: Int,
    val clientName: String? = null,
)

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

    private data class CachedVideo(
        val audioUrl: String,
        val audioItag: Int,
        val videoUrl: String,
        val videoItag: Int,
        val expiresAtMs: Long,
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
        val format = pickAudioFormat(player.audioFormats, qualityProvider())
            ?: throw IOException("No playable audio stream for this song.")
        val expiresAt = player.absoluteExpiryMs(now) ?: (now + 5 * 60 * 1000L)
        urlCache[songId] = CachedUrl(format.url!!, expiresAt, format.itag, format.contentLength, player.clientName)
        return ResolvedStream(format, player.clientName)
    }

    /**
     * Resolve the audio + video tracks for the in-player video view, or null when the
     * song has no playable video track. The audio track is always the best available
     * stream; the audio URL is also stored for normal playback so leaving video mode
     * never resolves the song twice.
     */
    suspend fun resolveVideo(songId: String): ResolvedVideo? {
        val now = System.currentTimeMillis()
        videoCache[songId]?.let { cached ->
            if (now < cached.expiresAtMs) {
                return ResolvedVideo(
                    cached.audioUrl, cached.audioItag, cached.videoUrl, cached.videoItag, cached.clientName,
                )
            }
            videoCache.remove(songId)
        }
        val player = youTube.player(songId)
        if (!player.isPlayable) return null
        val audio = pickAudioFormat(player.audioFormats, AudioQuality.HIGH) ?: return null
        val video: VideoFormat = pickVideoFormat(player.videoFormats) ?: return null
        val audioUrl = audio.url ?: return null
        val videoUrl = video.url ?: return null
        val expiresAt = player.absoluteExpiryMs(now) ?: (now + 5 * 60 * 1000L)
        urlCache[songId] = CachedUrl(audioUrl, expiresAt, audio.itag, audio.contentLength, player.clientName)
        videoCache[songId] = CachedVideo(audioUrl, audio.itag, videoUrl, video.itag, expiresAt, player.clientName)
        return ResolvedVideo(audioUrl, audio.itag, videoUrl, video.itag, player.clientName)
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
        private val videoCache = mutableMapOf<String, CachedVideo>()

        /** Drop one song's cached URL (used by the 403 retry path in ResolvingDataSource). */
        fun evict(songId: String) {
            urlCache.remove(songId)
            videoCache.remove(songId)
        }

        /** Clear all cached stream URLs (Settings: Clear cache). */
        fun clearCaches() {
            urlCache.clear()
            videoCache.clear()
        }
    }
}
