package com.velvet.app.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.velvet.app.BuildConfig
import java.io.IOException

/**
 * Intercepts fake songId URIs (MediaItems use `uri = songId`) and streams the resolved
 * googlevideo URL in SMALL FINITE RANGE WINDOWS, stitching them into one logical stream.
 *
 * Why windows (phone + PC verified 2026-12-15, see docs/TROUBLESHOOTING.md):
 * open-ended Range, no Range, full-file finite Range, and the `&range=` query suffix alone
 * all return HTTP 403 from googlevideo, while small finite windows (e.g. 256KB) return 206
 * for every format/User-Agent tested. ExoPlayer reads sequentially, so this stitches windows
 * transparently; seeks reopen at the target position with a fresh window.
 */
class ResolvingDataSource(
    private val context: Context,
    private val upstreamFactory: DefaultHttpDataSource.Factory,
    private val resolver: StreamResolver,
    /** Downloaded copy for a song id, if any: served locally instead of streaming. */
    private val localSourceProvider: (String) -> LocalAudioSource? = { null },
) : HttpDataSource {

    private val requestProperties = mutableMapOf<String, String>()
    private val transferListeners = mutableListOf<TransferListener>()
    private var windowSource: DataSource? = null
    private var httpSource: HttpDataSource? = null
    private var localSource: LocalAudioSource? = null
    private var streamUrl: Uri? = null
    private var currentSongId: String? = null
    private var currentItag: Int = 0
    /** Persona that served the current URL (diagnostics only, never logged with URLs). */
    private var currentClientName: String? = null
    private var position: Long = 0 // absolute position of the next byte to read

    private var limit: Long = UNSET_LONG // absolute end (exclusive) of this open, or UNSET

    override fun open(dataSpec: DataSpec): Long {
        closeQuietly()
        val uri = dataSpec.uri
        return if (uri.scheme == "http" || uri.scheme == "https") {
            currentSongId = null
            currentClientName = null
            currentItag = uri.getQueryParameter("itag")?.toIntOrNull() ?: 0
            streamUrl = uri
            position = dataSpec.position
            limit = if (dataSpec.length == UNSET_LONG) UNSET_LONG else dataSpec.position + dataSpec.length
            openWindow(dataSpec)
            if (limit == UNSET_LONG) UNSET_LONG else limit - dataSpec.position
        } else {
            val songId = uri.toString()
            currentSongId = songId
            val local = localSourceProvider(songId)
            if (local != null) {
                // Downloaded - play straight from disk/backup folder (works offline).
                localSource = local
                streamUrl = local.uri
                position = dataSpec.position
                limit = when {
                    dataSpec.length != UNSET_LONG -> dataSpec.position + dataSpec.length
                    local is LocalAudioSource.FileSource -> local.file.length()
                    else -> UNSET_LONG
                }
                openLocal(dataSpec)
                return if (limit == UNSET_LONG) UNSET_LONG else limit - dataSpec.position
            }
            val resolved = resolver.resolveStreamBlocking(songId)
            val format = resolved.format // throws IOException with reason
            currentItag = format.itag
            currentClientName = resolved.clientName
            val url = format.url ?: throw IOException("No playable stream URL for this song.")
            streamUrl = Uri.parse(url)
            position = dataSpec.position
            android.util.Log.i(
                TAG,
                "Open song=$songId persona=$currentClientName itag=$currentItag pos=${dataSpec.position}",
            )
            val total = format.contentLength ?: UNSET_LONG
            limit = when {
                dataSpec.length != UNSET_LONG -> dataSpec.position + dataSpec.length
                total != UNSET_LONG -> total
                else -> UNSET_LONG
            }
            openWindow(dataSpec)
            if (limit == UNSET_LONG) UNSET_LONG else limit - dataSpec.position
        }
    }

    /** Open the downloaded copy at [position] (synchronous local read, no windows). */
    private fun openLocal(template: DataSpec) {
        val local = localSource ?: throw IOException("No local copy for this song.")
        val source: DataSource = when (local) {
            is LocalAudioSource.FileSource -> FileDataSource()
            is LocalAudioSource.UriSource -> ContentDataSource(context)
        }
        windowSource = source
        httpSource = null
        transferListeners.forEach { source.addTransferListener(it) }
        val length = if (limit == UNSET_LONG) UNSET_LONG else limit - position
        val spec = DataSpec.Builder()
            .setUri(local.uri)
            .setPosition(position)
            .apply { if (length != UNSET_LONG) setLength(length) }
            .build()
        source.open(spec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            val source = windowSource ?: throw IOException("DataSource not opened")
            val read = source.read(buffer, offset, length)
            if (read > 0) {
                position += read
                return read
            }
            // Current window exhausted: move to the next window, unless truly at the end.
            if (limit != UNSET_LONG && position >= limit) return -1
            if (!openNextWindow()) return -1
        }
    }

    override fun close() {
        closeQuietly()
    }

    override fun getUri(): Uri? = windowSource?.uri ?: streamUrl

    override fun getResponseHeaders(): Map<String, List<String>> =
        httpSource?.responseHeaders ?: emptyMap()

    override fun getResponseCode(): Int = httpSource?.responseCode ?: -1

    override fun setRequestProperty(name: String, value: String) {
        requestProperties[name] = value
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
    }

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners += transferListener
        windowSource?.addTransferListener(transferListener)
    }

    /**
     * Open a [WINDOW_SIZE] finite-range window at [position]. Returns false at/after limit.
     *
     * Skip/seek failure mode (user report + QA-03): every skip or seek closes the
     * stream and opens a fresh window from a resolved googlevideo URL, and the
     * server intermittently rejects a window with 403 (expired URL, or a URL tied
     * to the persona/format that resolved it). Retrying with the *same* URL (or a
     * cached one) fails identically and ExoPlayer lands in terminal ERROR —
     * playback "stops" until the user presses Play again (which re-prepares).
     * So per window: up to [MAX_WINDOW_ATTEMPTS] attempts, each time evicting the
     * cached URL and re-resolving from scratch before giving up.
     */
    private fun openWindow(template: DataSpec): Boolean {
        if (limit != UNSET_LONG && position >= limit) return false
        var attempt = 0
        var windowSize = WINDOW_SIZE
        while (true) {
            val endExclusive =
                if (limit == UNSET_LONG) position + windowSize else minOf(limit, position + windowSize)
            val windowLength = endExclusive - position
            if (windowLength <= 0) return false
            closeQuietly()
            val source = upstreamFactory.createDataSource()
            windowSource = source
            httpSource = source
            transferListeners.forEach { source.addTransferListener(it) }
            val url = streamUrl ?: throw IOException("No stream URL resolved.")
            val windowSpec = template.buildUpon()
                .setUri(url)
                .setPosition(position)
                .setLength(windowLength)
                .setHttpRequestHeaders(template.httpRequestHeaders + requestProperties)
                .build()
            try {
                val opened = source.open(windowSpec)
                if (opened == 0L && windowLength > 0) {
                    throw IOException("Stream server returned no data at byte $position.")
                }
                recordBoundary(ok = true, pos = position)
                return true
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                // 416: requested range starts at/after the end of the file.
                if (e.responseCode == 416) return false
                val songId = currentSongId
                // 403/410 mid-stream means this URL stopped serving at this offset
                // (OTF-segmented hosts only serve the first segment over plain HTTP).
                // Retry with a freshly resolved URL; after that, retry once more with a
                // smaller window (some hosts cap the accepted range size). Never retry
                // the same capped host indefinitely.
                if ((e.responseCode == 403 || e.responseCode == 410) &&
                    attempt < MAX_WINDOW_ATTEMPTS - 1 && songId != null
                ) {
                    attempt++
                    android.util.Log.w(
                        TAG,
                        "HTTP ${e.responseCode} at pos=$position itag=$currentItag " +
                            "persona=$currentClientName attempt=$attempt window=$windowSize",
                    )
                    if (attempt >= 2) windowSize = (windowSize / 4).coerceAtLeast(MIN_WINDOW_SIZE)
                    StreamResolver.evict(songId)
                    val fresh = resolver.resolveStreamBlocking(songId)
                    // Never splice a different format into the open stream: switching
                    // codec/bitrate mid-song decodes as noise from here on.
                    if (fresh.format.itag != currentItag) throw e
                    currentClientName = fresh.clientName
                    android.util.Log.w(
                        TAG,
                        "Retrying with fresh URL persona=$currentClientName at pos=$position",
                    )
                    streamUrl = Uri.parse(fresh.format.url ?: throw e)
                    if (limit == UNSET_LONG) fresh.format.contentLength?.let { limit = it }
                    continue
                }
                android.util.Log.w(
                    TAG,
                    "Giving up at pos=$position itag=$currentItag persona=$currentClientName " +
                        "after $attempt retries",
                )
                recordBoundary(ok = false, pos = position)
                throw e
            }
        }
    }

    private fun openNextWindow(): Boolean {
        if (localSource != null) {
            openLocal(DataSpec.Builder().setUri(localSource!!.uri).build())
            return true
        }
        // Template is only used for its headers/keys; position/uri/length are overwritten.
        val url = streamUrl ?: return false
        val template = DataSpec.Builder().setUri(url).setPosition(position).build()
        return openWindow(template)
    }

    private fun closeQuietly() {
        runCatching { windowSource?.close() }
        windowSource = null
        httpSource = null
        localSource = null
    }

    /**
     * Boundary instrumentation (debug builds only, no URLs logged): per
     * song+itag, tracks the last window-start that succeeded and the first that
     * failed — the segment boundary lies in (lastOk, firstFail]. This is the
     * data a future DASH-manifest generator needs, and it proves in logcat
     * exactly where plain range windows stop being accepted per format.
     */
    private fun recordBoundary(ok: Boolean, pos: Long) {
        val key = "${currentSongId ?: "?"}|$currentItag"
        var narrowed = false
        var lastOk = -1L
        var firstFail = Long.MAX_VALUE
        synchronized(boundaries) {
            val entry = boundaries.getOrPut(key) { longArrayOf(-1L, Long.MAX_VALUE) }
            if (ok && pos > entry[0]) {
                entry[0] = pos
                narrowed = true
            }
            if (!ok && pos < entry[1]) {
                entry[1] = pos
                narrowed = true
            }
            lastOk = entry[0]
            firstFail = entry[1]
        }
        if (BuildConfig.DEBUG && (narrowed || !ok)) {
            android.util.Log.d(
                "BoundaryLog",
                "song=$currentSongId itag=$currentItag pos=$pos ok=$ok " +
                    "lastOkStart=$lastOk firstFailStart=${if (firstFail == Long.MAX_VALUE) -1 else firstFail}",
            )
        }
    }

    companion object {
        private const val TAG = "ResolvingDataSource"

        /** 256KB windows are safely under the server's accepted finite-range size (PC-verified). */
        const val WINDOW_SIZE = 256 * 1024L
        /** Smallest range window tried before giving up (hosts may cap accepted range size). */
        const val MIN_WINDOW_SIZE = 32 * 1024L
        const val UNSET_LONG = -1L
        /** Attempts per window before surfacing the error (plain, fresh resolve, smaller window). */
        const val MAX_WINDOW_ATTEMPTS = 3

        /** Per "songId|itag" -> [lastOkStart, firstFailStart] boundary tracking. */
        private val boundaries = mutableMapOf<String, LongArray>()
    }
}

/** Factory creating [ResolvingDataSource]s over Media3's DefaultHttpDataSource. */
class ResolvingDataSourceFactory(
    private val context: Context,
    private val resolver: StreamResolver,
    /** Downloaded copy for a song id, if any (served locally instead of streaming). */
    private val localSourceProvider: (String) -> LocalAudioSource? = { null },
) : HttpDataSource.Factory {
    private var defaultRequestProperties: Map<String, String> = emptyMap()

    override fun setDefaultRequestProperties(
        requestProperties: Map<String, String>,
    ): HttpDataSource.Factory {
        defaultRequestProperties = requestProperties
        return this
    }

    override fun createDataSource(): HttpDataSource {
        val upstreamFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Velvet/0.3.0 (Android; Media3)")
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(defaultRequestProperties)
        return ResolvingDataSource(context, upstreamFactory, resolver, localSourceProvider)
    }
}
