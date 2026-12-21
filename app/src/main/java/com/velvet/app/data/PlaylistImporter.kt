package com.velvet.app.data

import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.YouTube
import com.velvet.core.classifiedKind
import com.velvet.core.isPlayableSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** One track read from an external playlist link (title + artist, or an already-matched song). */
data class ImportedTrack(
    val title: String,
    val artist: String,
    /** Set when the service already gave a playable song (YouTube Music links). */
    val matched: SongItem? = null,
)

/** A playlist read from an external service link. */
data class ImportedPlaylist(
    val name: String,
    val tracks: List<ImportedTrack>,
    /** Distinct track count before the [PlaylistImporter.MAX_TRACKS] cap. */
    val originalCount: Int = tracks.size,
)

/** Service behind a pasted playlist link. */
enum class ImportService { DEEZER, SPOTIFY, YOUTUBE_MUSIC }

/**
 * Imports a public playlist from a pasted link:
 * - Deezer `deezer.com/playlist/<id>` - public JSON API, no account needed;
 * - Spotify `open.spotify.com/playlist/<id>` - public embed page (the API needs OAuth);
 * - YouTube Music `music.youtube.com/playlist?list=<id>` - innertube browse.
 * Tracks are matched to playable YouTube Music songs with [YouTube] search; the caller
 * creates the local playlist from the results. Network reads run on IO.
 */
class PlaylistImporter(private val youTube: YouTube) {

    /**
     * Reads the playlist behind [link]. Throws [IllegalArgumentException]/[IllegalStateException]
     * with a message that can be shown to the user as-is.
     */
    suspend fun fetch(link: String): ImportedPlaylist {
        val trimmed = link.trim()
        var service = detectService(trimmed)
        var url = trimmed
        if (service == null && trimmed.startsWith("http", ignoreCase = true)) {
            // Short links (spotify.link, deezer.page.link) redirect to the real page.
            url = resolveRedirect(trimmed)
            service = detectService(url)
        }
        val playlist = when (service) {
            ImportService.DEEZER -> fetchDeezer(playlistId(url, DEEZER_LINK))
            ImportService.SPOTIFY -> fetchSpotify(playlistId(url, SPOTIFY_LINK))
            ImportService.YOUTUBE_MUSIC -> fetchYouTubeMusic(playlistId(url, YOUTUBE_LINK))
            null -> throw IllegalArgumentException(
                "Paste a Spotify, Deezer or YouTube Music playlist link."
            )
        }
        val distinct = playlist.tracks.distinctBy { "${it.title.lowercase()}|${it.artist.lowercase()}" }
        return playlist.copy(
            tracks = distinct.take(MAX_TRACKS),
            originalCount = distinct.size,
        )
    }

    /** Score a good match needs before the plain search is trusted without a retry. */
    private val goodEnoughForArtist = 6
    private val goodEnoughWithoutArtist = 4

    /** Match one imported track to a playable song; null when search has no good result. */
    suspend fun match(track: ImportedTrack): SongItem? {
        track.matched?.let { return it }
        val title = track.title.trim()
        val artist = track.artist.trim()
        if (title.isBlank()) return null
        val firstQuery = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        var best = bestMatch(youTube.search(firstQuery), title, artist)
        val goodEnough = if (artist.isNotBlank()) goodEnoughForArtist else goodEnoughWithoutArtist
        if (best == null || best.second < goodEnough) {
            // The plain search drifted (slowed/sped-up uploads, covers, wrong artist):
            // ask again with explicit official-audio terms and keep the better match.
            val retryQuery = if (artist.isNotBlank()) "$title $artist official audio"
            else "$title official audio"
            val retry = bestMatch(youTube.search(retryQuery), title, artist)
            if (retry != null && (best == null || retry.second > best.second)) best = retry
        }
        return best?.first
    }

    /** Highest-scoring playable result whose title relates to the imported one. */
    private fun bestMatch(results: List<SongItem>, title: String, artist: String): Pair<SongItem, Int>? {
        val target = normalizeTitle(title)
        if (target.isBlank()) return null
        return results.filter { it.isPlayableSong }
            .map { it to score(it, target, artist) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
    }

    private suspend fun fetchDeezer(id: String): ImportedPlaylist {
        val json = JSONObject(fetchText("https://api.deezer.com/playlist/$id"))
        json.optJSONObject("error")?.let { error ->
            throw IllegalStateException(
                error.optString("message").ifBlank { "That Deezer playlist is not available." }
            )
        }
        val tracks = json.optJSONObject("tracks")?.optJSONArray("data")
        val list = buildList {
            for (i in 0 until (tracks?.length() ?: 0)) {
                val track = tracks?.optJSONObject(i) ?: continue
                val title = track.optString("title")
                val artist = track.optJSONObject("artist")?.optString("name").orEmpty()
                if (title.isNotBlank()) add(ImportedTrack(title, artist))
            }
        }
        if (list.isEmpty()) throw IllegalStateException("That Deezer playlist has no tracks.")
        return ImportedPlaylist(json.optString("title").ifBlank { "Deezer playlist" }, list)
    }

    private suspend fun fetchSpotify(id: String): ImportedPlaylist =
        parseSpotifyEmbed(fetchText("https://open.spotify.com/embed/playlist/$id"))

    private suspend fun fetchYouTubeMusic(id: String): ImportedPlaylist {
        val page = youTube.browsePage("VL$id")
        val items = page.sections.flatMap { it.items }
            .filter { it.isPlayableSong }
            .distinctBy { it.id }
        if (items.isEmpty()) throw IllegalStateException("That YouTube Music playlist has no songs.")
        return ImportedPlaylist(
            name = page.header?.title?.takeIf { it.isNotBlank() } ?: "YouTube Music playlist",
            tracks = items.map { ImportedTrack(it.title, it.artist, matched = it) },
        )
    }

    // ---- Networking ----

    private suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
        var target = URL(url)
        repeat(MAX_REDIRECTS + 1) {
            val connection = target.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            try {
                when (val code = connection.responseCode) {
                    in 200..299 -> return@withContext connection.inputStream
                        .bufferedReader(Charsets.UTF_8).use { it.readText() }
                    in 300..399 -> {
                        val location = connection.getHeaderField("Location")
                            ?: throw IllegalStateException("The playlist link redirected nowhere.")
                        target = URL(target, location)
                    }
                    else -> throw IllegalStateException("The service answered with HTTP $code.")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException("The playlist link redirected too many times.")
    }

    /** Final URL after following redirects (short links), without reading the page. */
    private suspend fun resolveRedirect(url: String): String = withContext(Dispatchers.IO) {
        var target = URL(url)
        repeat(MAX_REDIRECTS) {
            val connection = target.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            try {
                if (connection.responseCode in 300..399) {
                    val location = connection.getHeaderField("Location") ?: return@withContext target.toString()
                    target = URL(target, location)
                } else {
                    return@withContext target.toString()
                }
            } finally {
                connection.disconnect()
            }
        }
        target.toString()
    }

    companion object {
        /** Track cap per import: every track costs one YouTube Music search. */
        const val MAX_TRACKS = 100
        private const val MAX_REDIRECTS = 5
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    }
}

// ---- Pure link/HTML helpers (unit-tested) ----

internal val DEEZER_LINK = Regex("""deezer\.com/(?:[a-z]{2}/)?playlist/(\d+)""", RegexOption.IGNORE_CASE)
internal val SPOTIFY_LINK =
    Regex("""spotify\.com/(?:[a-z-]{2,8}/)?playlist/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
internal val YOUTUBE_LINK =
    Regex("""(?:music\.)?youtube\.com/.*[?&]list=([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)

/** Service for a playlist link, or null when it is not a supported one. */
internal fun detectService(link: String): ImportService? = when {
    DEEZER_LINK.containsMatchIn(link) -> ImportService.DEEZER
    SPOTIFY_LINK.containsMatchIn(link) -> ImportService.SPOTIFY
    YOUTUBE_LINK.containsMatchIn(link) -> ImportService.YOUTUBE_MUSIC
    else -> null
}

private fun playlistId(url: String, regex: Regex): String =
    regex.find(url)?.groupValues?.get(1)
        ?: throw IllegalArgumentException("Could not read the playlist id from that link.")

/**
 * Spotify's public embed page: playlist name in `<title>`, one `<li data-testid="tracklist-row...">`
 * per track with the title in an `h3.TracklistRow_title` and the artists in
 * `h4.TracklistRow_subtitle` (explicit badge span stripped).
 */
internal fun parseSpotifyEmbed(html: String): ImportedPlaylist {
    val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        .find(html)?.groupValues?.get(1)
        ?.let(::decodeHtmlEntities)
        ?.replace(Regex("""\s*[-|]\s*Spotify.*$"""), "")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?: "Spotify playlist"
    val tracks = Regex("""<li[^>]*data-testid="tracklist-row[^"]*"[^>]*>(.*?)</li>""", RegexOption.DOT_MATCHES_ALL)
        .findAll(html)
        .mapNotNull { row ->
            val block = row.groupValues[1]
            val trackTitle = spotifyField(block, "TracklistRow_title")
            if (trackTitle.isBlank()) return@mapNotNull null
            val artists = spotifyField(block, "TracklistRow_subtitle")
            ImportedTrack(trackTitle, artists.substringBefore(',').trim())
        }
        .toList()
    if (tracks.isEmpty()) throw IllegalStateException("That Spotify playlist has no tracks (is it public?).")
    return ImportedPlaylist(title, tracks)
}

private fun spotifyField(block: String, marker: String): String {
    val withoutTags = block.replace(Regex("""<span[^>]*TracklistRow_tag[^>]*>.*?</span>"""), " ")
    val raw = Regex("""<h[34][^>]*class="[^"]*$marker[^"]*"[^>]*>(.*?)</h[34]>""", RegexOption.DOT_MATCHES_ALL)
        .find(withoutTags)?.groupValues?.get(1) ?: return ""
    return decodeHtmlEntities(raw.replace(Regex("<[^>]+>"), " "))
        .replace(Regex("\\s+"), " ")
        .trim()
}

/** Decode the HTML entities that appear in Spotify's server-rendered markup. */
internal fun decodeHtmlEntities(text: String): String = text
    .replace("&amp;", "&")
    .replace("&quot;", "\"")
    .replace("&#x27;", "'")
    .replace("&#39;", "'")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&nbsp;", " ")
    .replace(Regex("""&#x([0-9a-fA-F]+);""")) { match ->
        match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
    }
    .replace(Regex("""&#(\d+);""")) { match ->
        match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
    }

/** Lowercase, punctuation-free title for match scoring. */
internal fun normalizeTitle(title: String): String = title.lowercase()
    .replace(Regex("""[^a-z0-9 ]"""), " ")
    .replace(Regex("\\s+"), " ")
    .trim()

/** How well a candidate title matches the imported one ("FROST MARK" counts as "Frostmark"). */
internal fun titleScore(candidate: String, targetTitle: String): Int {
    if (targetTitle.isBlank()) return 0
    val title = normalizeTitle(candidate)
    val compact = title.replace(" ", "")
    val targetCompact = targetTitle.replace(" ", "")
    return when {
        title == targetTitle || compact == targetCompact -> 4
        title.contains(targetTitle) || targetTitle.contains(title) ||
            compact.contains(targetCompact) || targetCompact.contains(compact) -> 2
        else -> 0
    }
}

/** Words that mark an upload as a rework, not the plain studio track. */
private val VARIANT_WORDS = listOf(
    "slowed", "reverb", "sped up", "speed up", "spedup", "slowed down", "nightcore",
    "8d", "bass boosted", "bassboost", "lofi", "lo fi", "cover", "karaoke",
    "instrumental", "remix", "mashup", "parody", "ringtone", "chopped", "screwed",
    "extended", "acoustic", "live", "demo", "tiktok", "fan made", "ai cover",
)
private const val VARIANT_PENALTY = 5

/**
 * Penalty for slowed/sped-up/cover style words in the candidate title that the
 * imported title does not have itself (a song really called "Live Forever" is fine).
 */
internal fun variantPenalty(candidateTitle: String, normalizedTarget: String): Int {
    val title = normalizeTitle(candidateTitle)
    if (title.isBlank()) return 0
    val count = VARIANT_WORDS.distinct().count { raw ->
        val word = normalizeTitle(raw)
        if (word.isBlank()) return@count false
        val pattern = Regex("(^| )${Regex.escape(word)}( |$)")
        pattern.containsMatchIn(title) && !pattern.containsMatchIn(normalizedTarget)
    }
    return count * VARIANT_PENALTY
}

/** Candidate artist contains the imported artist (or the other way round). */
internal fun artistMatches(candidateArtist: String, artist: String): Boolean {
    val wanted = normalizeTitle(artist).replace(" ", "")
    val got = normalizeTitle(candidateArtist).replace(" ", "")
    if (wanted.isBlank() || got.isBlank()) return false
    return got.contains(wanted) || wanted.contains(got)
}

/** Prefer the plain studio track by the right artist; punish variants and wrong artists. */
internal fun score(item: SongItem, targetTitle: String, artist: String): Int {
    val title = titleScore(item.title, targetTitle)
    if (title == 0) return 0
    var score = title
    if (artist.isNotBlank()) score += if (artistMatches(item.artist, artist)) 3 else -4
    score -= variantPenalty(item.title, targetTitle)
    if (item.classifiedKind == ItemKind.SONG) score += 1
    return score
}
