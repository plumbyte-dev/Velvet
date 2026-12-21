package com.velvet.core

/** Known type labels that can prefix a subtitle ("Song - Artist - ..."). */
private val KNOWN_TYPE_LABELS = setOf(
    "Song", "Video", "Episode", "Artist", "Playlist", "Single", "Album", "Profile", "Podcast", "EP", "Live"
)

/** An artist/channel linked from a row's subtitle runs (browseId is the channel/artist id when present). */
data class ArtistRef(val name: String, val browseId: String? = null)

/** An album linked from a row (browse songs carry their album in the third flex column, MPREb id). */
data class AlbumRef(val title: String, val browseId: String? = null)

/**
 * A catalogue item from search/browse (parser v2, A1). Playable items have a non-blank [id] (videoId);
 * album/artist/playlist rows have an empty id and a [browseId] instead.
 * Taxonomy fields ([kind], [musicVideoType], [badges], [artistRefs], [albumRef], [durationMs],
 * [sectionTitle]) are captured by the parser; see Taxonomy.kt (`classifiedKind`, surfaces allowlist).
 * Manually built items (Room/DataStore) may leave them default — classification then falls back to
 * subtitle signals. Only fields Velvet uses; rest of the JSON is ignored.
 */
data class SongItem(
    val id: String,
    val title: String,
    /** Second flex-column text as-is (e.g. "Song - Artist - 3:34" or "Artist - 536K views", with bullet separators). */
    val subtitle: String = "",
    val durationText: String? = null,
    val thumbnailUrl: String? = null,
    val browseId: String? = null,
    /** Classified kind (A1). UNKNOWN means "classify from signals" — use [classifiedKind]. */
    val kind: ItemKind = ItemKind.UNKNOWN,
    /** Raw `musicVideoType` signal (e.g. MUSIC_VIDEO_TYPE_ATV/OMV/UGC/PODCAST_EPISODE), when the row carried one. */
    val musicVideoType: String? = null,
    /** Raw badge icon types from `musicInlineBadgeRenderer` (e.g. MUSIC_EXPLICIT_BADGE). */
    val badges: List<String> = emptyList(),
    /** Artist/channel runs linked from the subtitle column, in order. */
    val artistRefs: List<ArtistRef> = emptyList(),
    /** Linked album (third column on browse song rows), when present. */
    val albumRef: AlbumRef? = null,
    /** Parsed duration in milliseconds from [durationText], when a duration segment exists. */
    val durationMs: Long? = null,
    /** Shelf/section header this item was parsed under (browse carousels), when known. */
    val sectionTitle: String? = null,
    /** Raw destination page type for catalogue rows (e.g. MUSIC_PAGE_TYPE_ALBUM), when known. */
    val destinationPageType: String? = null,
    /** Browse endpoint `params` for the destination (category/album pages may need it; A2). */
    val browseParams: String? = null,
    /** True when a duration came from the row's fixed column (album-track signature; A2). */
    val hasFixedColumnDuration: Boolean = false,
) {
    val isPlayable: Boolean get() = id.isNotBlank()

    /** First known type label anywhere in the subtitle ("Song", "Artist", ...), else "". */
    val typeLabel: String get() = subtitleSegments().firstOrNull { it in KNOWN_TYPE_LABELS } ?: ""

    /**
     * Artist name for display: first segment that is not a type label, duration, play/view count, or year.
     * (Live responses put these segments in varying order, e.g. "Song - Artist - plays" and
     * "4:04 - Song - Bad Bunny" both occur; picking the first segment blindly shows the duration.)
     */
    val artist: String get() = artistRefs.firstOrNull()?.name ?: subtitleSegments().firstOrNull { segment ->
        segment !in KNOWN_TYPE_LABELS &&
            !segment.matches(Regex("""\d+:\d{2}(:\d{2})?""")) &&
            !segment.matches(Regex("""[\d.]+\s*[KMB]?\s*(plays|views|followers|subscribers).*""", RegexOption.IGNORE_CASE)) &&
            !segment.matches(Regex("""(19|20)\d{2}"""))
    }.orEmpty()

    /** Clean subtitle for UI: artist only (drops type label and plays/views counts). */
    val displaySubtitle: String get() = artist

    private fun subtitleSegments(): List<String> =
        subtitle.split('\u2022').map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * Rewrite a thumbnail URL to a sharper variant for full-screen display.
 * YouTube thumbnails: hqdefault -> maxresdefault. googleusercontent: size params -> 1000px.
 * Other URLs are returned unchanged. The UI must fall back to the original URL on load error
 * (maxresdefault does not exist for every video).
 */
fun highResArtworkUrl(url: String?): String? {
    val u = url?.takeIf { it.isNotBlank() } ?: return null
    return when {
        u.contains("i.ytimg.com/vi/") ->
            u.replace(Regex("/(hqdefault|mqdefault|sddefault|maxresdefault)\\.jpg"), "/maxresdefault.jpg")
        u.contains("googleusercontent.com") -> when {
            Regex("=w\\d+-h\\d+").containsMatchIn(u) -> Regex("=w\\d+-h\\d+").replace(u, "=w1000-h1000")
            Regex("=s\\d+").containsMatchIn(u) -> Regex("=s\\d+").replace(u, "=s1000")
            else -> u
        }
        else -> u
    }
}

/** One audio-only adaptive format from a player response. */
data class AudioFormat(
    val itag: Int,
    val mimeType: String,
    val bitrate: Int,
    /** Plain URL for ANDROID/ANDROID_VR personas; null means ciphered/absent (not playable as-is). */
    val url: String? = null,
    val contentLength: Long? = null,
    val audioSampleRate: Int? = null,
    val loudnessDb: Double? = null,
) {
    /** e.g. `audio/webm; codecs="opus"` -> `opus` */
    val codecs: String? get() = mimeType.substringAfter("codecs=", "").trim('"').ifBlank { null }
}

/** One video-only adaptive format from a player response (used by the in-player video view). */
data class VideoFormat(
    val itag: Int,
    val mimeType: String,
    val bitrate: Int,
    /** Plain URL (VISIONOS 0.1 returns direct, complete, seekable URLs); null when ciphered/absent. */
    val url: String? = null,
    val contentLength: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
)

/** Parsed player response. [isPlayable] requires OK + at least one audio format with a plain url. */
data class PlayerResult(
    val status: String?,
    val reason: String?,
    val videoId: String?,
    val title: String?,
    val author: String?,
    val lengthSeconds: Long?,
    val expiresInSeconds: Long?,
    val audioFormats: List<AudioFormat> = emptyList(),
    /** Innertube persona that produced this response (e.g. VISIONOS, ANDROID). Diagnostics only. */
    val clientName: String? = null,
    /** Video-only adaptive formats (for the in-player video view); empty when none came back. */
    val videoFormats: List<VideoFormat> = emptyList(),
) {
    val isPlayable: Boolean get() = status == "OK" && audioFormats.any { it.url != null }

    /** True when a video track with a plain url is available for the in-player video view. */
    val hasVideo: Boolean get() = videoFormats.any { it.url != null }
    /** Absolute expiry for the url cache: now + expiresInSeconds (never store a bare duration). */
    fun absoluteExpiryMs(nowMs: Long): Long? = expiresInSeconds?.let { nowMs + it * 1000 }
}

/** Audio quality preference (Settings, M5). M2 barebones defaults to [AUTO]. */
enum class AudioQuality { AUTO, HIGH, LOW }

/**
 * Pick the audio format to play from [formats] (all must have a plain url to be candidates).
 * AUTO and HIGH always pick the best stream: highest-bitrate webm/opus (the fullest guest
 * format YouTube serves, ~160 kbps VBR), else the best bitrate of any codec. LOW picks the
 * smallest candidate (data saving). Returns null if nothing is playable.
 *
 * The old "previously played itag" stickiness was removed: a song once played in LOW stayed
 * low-quality for the rest of the session even after switching back to AUTO/HIGH.
 * Opus-first: WebM segments are true byte slices of the file, so the windowed range
 * addressing in ResolvingDataSource works for Opus at any offset; AAC/MP4 segments are
 * standalone fragments and are only a fallback.
 */
fun pickAudioFormat(
    formats: List<AudioFormat>,
    quality: AudioQuality = AudioQuality.AUTO,
): AudioFormat? {
    val candidates = formats.filter { it.url != null }
    if (candidates.isEmpty()) return null
    if (quality == AudioQuality.LOW) return candidates.minByOrNull { it.bitrate }
    val opus = candidates.filter { it.mimeType.startsWith("audio/webm") && it.codecs == "opus" }
    return (opus.ifEmpty { candidates }).maxByOrNull { it.bitrate }
}

/**
 * Pick the video track for the in-player video view: H.264/AVC MP4 (hardware-decoded on
 * every Android device) at up to 720p, highest resolution then bitrate in that range; then
 * any MP4 up to 1080p; then the lowest-bitrate track (saves data on 1080p+-only videos);
 * webm/av1 only when no MP4 exists. Null when no video track has a plain url.
 */
fun pickVideoFormat(formats: List<VideoFormat>): VideoFormat? {
    val candidates = formats.filter { it.url != null }
    if (candidates.isEmpty()) return null
    val mp4 = candidates.filter { it.mimeType.startsWith("video/mp4") }
    val pool = mp4.ifEmpty { candidates }
    val sized = pool.filter { (it.height ?: 0) > 0 }
    if (sized.isEmpty()) return pool.maxByOrNull { it.bitrate }
    val byQuality = compareBy<VideoFormat>({ it.height ?: 0 }, { it.bitrate })
    return sized.filter { (it.height ?: 0) <= 720 }.maxWithOrNull(byQuality)
        ?: sized.filter { (it.height ?: 0) <= 1080 }.maxWithOrNull(byQuality)
        ?: sized.minByOrNull { it.bitrate }
}

/** Parsed `next` response: queue items, which one is selected, whether more can be loaded. */
data class NextResult(
    val items: List<SongItem>,
    val selectedIndex: Int = -1,
    val hasContinuation: Boolean = false,
)
