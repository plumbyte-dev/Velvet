package com.velvet.app.playback

import com.velvet.core.AudioFormat
import com.velvet.core.AudioQuality
import com.velvet.core.PlayerResult
import com.velvet.core.YouTube
import com.velvet.core.YouTubeClient
import com.velvet.core.pickAudioFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A resolved, playable audio stream for a songId (+ the persona that served it, for diagnostics). */
data class ResolvedStream(val format: AudioFormat, val clientName: String? = null)

/**
 * Just-in-time stream resolving (M2/M5):
 * shared in-memory URL cache (absolute expiry) -> [YouTube.player] cascade -> [pickAudioFormat]
 * using the saved audio-quality preference -> stream check -> cache.
 * The caches live in the companion object so Settings "Clear cache" can evict them
 * from the UI process side (same process as the service in v1).
 * Thread-safe enough for ExoPlayer's single loader thread + occasional reuse.
 *
 * Every fresh resolve checks that the chosen stream URL really serves bytes before the
 * player gets it (one small ranged GET with the same User-Agent playback uses). YouTube
 * can answer a persona with playability OK and still reject that URL for the caller's
 * network; without the check the player received the dead URL, retried, resolved the same
 * dead URL again and skipped to the next song. Now a rejected URL falls through to the
 * next persona, and then to the other formats of every persona that answered, until a
 * working stream is found.
 */
class StreamResolver(
    private val youTube: YouTube = YouTube(),
    private val qualityProvider: suspend () -> AudioQuality = { AudioQuality.AUTO },
    /** Checks that [format]'s url serves bytes (overridable in tests). */
    private val probe: suspend (AudioFormat) -> Boolean = ::probeStreamUrl,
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
        val quality = qualityProvider()
        // Personas that answered playable, with their formats already ordered (best first).
        val answered = mutableListOf<Pair<PlayerResult, List<AudioFormat>>>()
        var lastReason: String? = null
        // Pass 1: each persona in turn, trying only its preferred format.
        for (client in GUEST_CASCADE) {
            val result = youTube.player(songId, onlyClient = client)
            if (!result.isPlayable) {
                lastReason = result.reason ?: result.status
                continue
            }
            val ordered = orderedFormats(result.audioFormats, quality)
            answered += result to ordered
            val format = ordered.firstOrNull() ?: continue
            if (probe(format)) return cacheAndReturn(songId, result, format, now)
            lastReason = "stream rejected"
            android.util.Log.w(
                TAG,
                "Stream rejected: song=$songId itag=${format.itag} persona=${result.clientName}",
            )
        }
        // Pass 2: the remaining formats of every persona that answered (a rejected
        // preferred stream, for example the top opus bitrate, falls back to the next one).
        for ((player, ordered) in answered) {
            for (format in ordered.drop(1)) {
                if (probe(format)) return cacheAndReturn(songId, player, format, now)
                lastReason = "stream rejected"
                android.util.Log.w(
                    TAG,
                    "Stream rejected: song=$songId itag=${format.itag} persona=${player.clientName}",
                )
            }
        }
        if (lastReason == "stream rejected") {
            throw IOException("Couldn't load this song. Check your connection and try again.")
        }
        val why = lastReason ?: "unknown error"
        throw IOException("This song isn't available right now ($why). Try again or pick another song.")
    }

    private fun cacheAndReturn(
        songId: String,
        player: PlayerResult,
        format: AudioFormat,
        now: Long,
    ): ResolvedStream {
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
        private const val TAG = "StreamResolver"

        /** Guest personas in the order they are asked; the first working stream wins. */
        private val GUEST_CASCADE = listOf(
            YouTubeClient.VISIONOS_0_1,
            YouTubeClient.VISIONOS,
            YouTubeClient.ANDROID,
            YouTubeClient.ANDROID_VR,
        )

        /** Same User-Agent the playback data source sends, so the check matches real playback. */
        private const val PLAYBACK_USER_AGENT = "Velvet/0.3.0 (Android; Media3)"
        private const val PROBE_BYTES = 64 * 1024
        private const val PROBE_TIMEOUT_MS = 5_000

        private val urlCache = mutableMapOf<String, CachedUrl>()

        /**
         * The chosen format first (see [pickAudioFormat]), then every other playable
         * format: opus by bitrate (highest first), then the remaining codecs by bitrate.
         */
        fun orderedFormats(formats: List<AudioFormat>, quality: AudioQuality): List<AudioFormat> {
            val best = pickAudioFormat(formats, quality) ?: return emptyList()
            val rest = formats
                .filter { it.url != null && it !== best }
                .sortedWith(
                    compareByDescending<AudioFormat> { it.mimeType.startsWith("audio/webm") && it.codecs == "opus" }
                        .thenByDescending { it.bitrate }
                )
            return listOf(best) + rest
        }

        /** One small ranged GET: true when the host answers 200/206 and returns data. */
        private suspend fun probeStreamUrl(format: AudioFormat): Boolean = withContext(Dispatchers.IO) {
            val url = format.url ?: return@withContext false
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = PROBE_TIMEOUT_MS
                    readTimeout = PROBE_TIMEOUT_MS
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", PLAYBACK_USER_AGENT)
                    setRequestProperty("Range", "bytes=0-${PROBE_BYTES - 1}")
                }
                val code = conn.responseCode
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    return@withContext false
                }
                val read = conn.inputStream.use { it.read(ByteArray(1024)) }
                read > 0
            } catch (e: Exception) {
                false
            } finally {
                runCatching { conn?.disconnect() }
            }
        }

        /** Drop one song's cached URL (used by the 403 retry path in ResolvingDataSource). */
        fun evict(songId: String) {
            urlCache.remove(songId)
        }

        /** Clear all cached stream URLs (Settings: Clear cache). */
        fun clearCaches() {
            urlCache.clear()
        }
    }
}
