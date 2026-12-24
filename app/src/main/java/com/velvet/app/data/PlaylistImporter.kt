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
        fetchVelvet(trimmed)?.let { return it }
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
                "Paste a Spotify, Deezer, YouTube Music or Velvet playlist link."
            )
        }
        val distinct = playlist.tracks.distinctBy { "${it.title.lowercase()}|${it.artist.lowercase()}" }
        return playlist.copy(
            tracks = distinct.take(MAX_TRACKS),
            originalCount = distinct.size,
        )
    }

    /**
     * Match one imported track to a playable song; null when search has no good result.
     * [excludeIds] are songs already claimed by other tracks of the same import, so two
     * different tracks never collapse into one entry.
     */
    suspend fun match(track: ImportedTrack, excludeIds: Set<String> = emptySet()): SongItem? {
        track.matched?.let { return it }
        val title = track.title.trim()
        val artist = track.artist.trim()
        if (title.isBlank()) return null
        val target = MatchTarget(title)
        val pool = LinkedHashMap<String, SongItem>()
        fun collect(results: List<SongItem>) {
            for (item in results) {
                if (item.isPlayable && item.id !in excludeIds) pool.putIfAbsent(item.id, item)
            }
        }
        val queries = buildList {
            add(listOf(title, artist).filter { it.isNotBlank() }.joinToString(" "))
            if (artist.isNotBlank()) {
                add("$title $artist official audio")
                add("$title $artist topic")
            } else {
                add("$title official audio")
            }
        }
        collect(runCatching { youTube.search(queries[0]) }.getOrDefault(emptyList()))
        var best = bestMatch(pool.values, target, artist)
        if (best == null || !isStrong(best.first, target, artist)) {
            // The plain search drifted (slowed/sped-up uploads, covers, the wrong artist with
            // the same title): ask again with official-audio terms and keep the better match.
            for (query in queries.drop(1)) {
                collect(runCatching { youTube.search(query) }.getOrDefault(emptyList()))
            }
            val retry = bestMatch(pool.values, target, artist)
            if (retry != null && (best == null || retry.second > best.second)) best = retry
        }
        return best?.first
    }

    /** True when a result is the plain track by the right artist (no retry needed). */
    private fun isStrong(item: SongItem, target: MatchTarget, artist: String): Boolean =
        titleScore(item.title, target) >= EXACT_TITLE_SCORE &&
            variantPenalty(item.title, target.full) == 0 &&
            (artist.isBlank() || artistMatches(item.artist, artist))

    /** Highest-scoring result: right artist first, plain exact title only as a fallback. */
    private fun bestMatch(items: Collection<SongItem>, target: MatchTarget, artist: String): Pair<SongItem, Int>? {
        if (target.full.isBlank()) return null
        val eligible = items.filter { it.isPlayable && isMatchableKind(it) }
        if (eligible.isEmpty()) return null
        if (artist.isNotBlank()) {
            val rightArtist = eligible.filter { artistMatches(it.artist, artist) }
                .map { it to scoreCandidate(it, target, artist) }
                .filter { it.second > 0 }
            if (rightArtist.isNotEmpty()) return rightArtist.maxByOrNull { it.second }
            // No result by the right artist. Accept only a plain, exact-title song (never a
            // slowed/cover video or a random video channel) rather than dropping the track.
            return eligible
                .filter { it.classifiedKind == ItemKind.SONG }
                .filter {
                    titleScore(it.title, target) >= EXACT_TITLE_SCORE &&
                        variantPenalty(it.title, target.full) == 0
                }
                .map { it to scoreCandidate(it, target, "") }
                .filter { it.second > 0 }
                .maxByOrNull { it.second }
        }
        return eligible.map { it to scoreCandidate(it, target, "") }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
    }

    /**
     * A playlist shared from another Velvet app: every track already has its exact song id,
     * title and artist, so no YouTube Music search is needed and every track is kept.
     */
    private fun fetchVelvet(link: String): ImportedPlaylist? {
        val shared = PlaylistShare.decode(link) ?: return null
        if (shared.songs.isEmpty()) {
            throw IllegalStateException("That Velvet playlist has no tracks.")
        }
        val tracks = shared.songs.map { song ->
            ImportedTrack(
                title = song.title,
                artist = song.artistName,
                matched = SongItem(
                    id = song.songId,
                    title = song.title,
                    subtitle = song.artistName,
                    thumbnailUrl = song.thumbnailUrl,
                    durationMs = song.durationMs,
                    kind = ItemKind.SONG,
                ),
            )
        }
        return ImportedPlaylist(
            name = shared.name,
            tracks = tracks,
            originalCount = tracks.size,
        )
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
            // Keep every credited artist: a second artist can be the only match for the
            // same title sung by someone else, and two tracks can differ only by artist.
            val artists = spotifyField(block, "TracklistRow_subtitle")
            ImportedTrack(trackTitle, artists.trim())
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

/** Remove bracketed asides such as "(feat. X)", "[From ...]", "(Live)". */
internal fun stripBrackets(title: String): String = title
    .replace(Regex("""[\(\[\{][^\)\]\}]*[\)\]\}]"""), " ")
    .replace(Regex("\\s+"), " ")
    .trim()

/** Imported title in both forms: the full normalized title and the bracket-free base title. */
internal class MatchTarget(title: String) {
    val full: String = normalizeTitle(title)
    val base: String = normalizeTitle(stripBrackets(title)).ifBlank { full }
}

internal const val EXACT_TITLE_SCORE = 10
private const val ARTIST_BONUS = 8
private const val VARIANT_PENALTY = 6
private const val SONG_BONUS = 4
private const val MUSIC_VIDEO_BONUS = 2

/**
 * How well a candidate title matches the target: exact on the full or bracket-free title
 * ("Song" == "Song (Live)", "Flower In A Hurricane (feat. X) [From ...]" == "Flower In A Hurricane"),
 * lower when the target title is only part of the candidate ("Song (Official Video)").
 */
internal fun titleScore(candidate: String, targetTitle: String): Int =
    titleScore(candidate, MatchTarget(targetTitle))

private fun titleScore(candidate: String, target: MatchTarget): Int {
    if (target.full.isBlank()) return 0
    val candidateFull = normalizeTitle(candidate)
    val candidateBase = normalizeTitle(stripBrackets(candidate)).ifBlank { candidateFull }
    return maxOf(
        compareTitles(candidateFull, target.full),
        compareTitles(candidateBase, target.base),
        compareTitles(candidateFull, target.base),
        compareTitles(candidateBase, target.full),
    )
}

private fun compareTitles(candidate: String, target: String): Int {
    if (candidate.isBlank() || target.isBlank()) return 0
    val compactCandidate = candidate.replace(" ", "")
    val compactTarget = target.replace(" ", "")
    if (candidate == target || compactCandidate == compactTarget) return EXACT_TITLE_SCORE
    val paddedCandidate = " $candidate "
    val paddedTarget = " $target "
    if (target.length >= 3 && paddedCandidate.contains(paddedTarget)) return 7
    if (candidate.length >= 3 && paddedTarget.contains(paddedCandidate)) return 6
    return 0
}

/** Words that mark an upload as a rework, not the plain studio track. */
private val VARIANT_WORDS = listOf(
    "slowed", "reverb", "slowed reverb", "sped up", "speed up", "spedup", "slowed down",
    "nightcore", "8d", "8d audio", "bass boosted", "bassboost", "lofi", "lo fi", "cover",
    "karaoke", "instrumental", "remix", "mashup", "parody", "ringtone", "chopped", "screwed",
    "extended", "acoustic", "live", "demo", "tiktok", "fan made", "ai cover", "lyrics",
    "lyric video", "reaction", "teaser", "visualizer", "sped",
)

/**
 * Penalty for slowed/sped-up/cover/lyrics style words in the candidate title that the
 * imported title does not have itself (a song really called "Live Forever" is fine).
 */
internal fun variantPenalty(candidateTitle: String, normalizedTarget: String): Int {
    val title = normalizeTitle(candidateTitle)
    if (title.isBlank()) return 0
    val target = normalizeTitle(normalizedTarget)
    val count = VARIANT_WORDS.distinct().count { raw ->
        val word = normalizeTitle(raw)
        if (word.isBlank()) return@count false
        val pattern = Regex("(^| )${Regex.escape(word)}( |$)")
        pattern.containsMatchIn(title) && !pattern.containsMatchIn(target)
    }
    return count * VARIANT_PENALTY
}

/** Artist tokens, split on the usual "A, B & C feat. D" separators. */
private fun artistParts(artist: String): List<String> =
    artist.lowercase()
        .split(Regex(""",|&|;|/|\band\b|\bfeat\.?\b|\bft\.?\b|\bwith\b|\bx\b"""))
        .map { it.replace(Regex("""[^a-z0-9]"""), "") }
        .filter { it.length >= 3 }

/**
 * Candidate artist matches the imported one: either string contains the other, or one of
 * the credited artists matches ("Jamie Miller" matches "Jamie Miller & Antonio Cipriano",
 * "Justice, Tame Impala, SZA" matches "Justice, Tame Impala, SZA & Grand Theft Auto VI").
 */
internal fun artistMatches(candidateArtist: String, artist: String): Boolean {
    val wanted = normalizeTitle(artist).replace(" ", "")
    val got = normalizeTitle(candidateArtist).replace(" ", "")
    if (wanted.isBlank() || got.isBlank()) return false
    if (got.contains(wanted) || wanted.contains(got)) return true
    val wantedParts = artistParts(artist)
    val gotParts = artistParts(candidateArtist)
    return wantedParts.any { w -> gotParts.any { g -> g == w || g.contains(w) || w.contains(g) } }
}

/** "Song" (official audio track) and official music videos/artist videos are matchable. */
private fun isMatchableKind(item: SongItem): Boolean = when (item.classifiedKind) {
    ItemKind.SONG, ItemKind.MUSIC_VIDEO, ItemKind.VIDEO -> true
    else -> false
}

/** Prefer the plain studio track by the right artist; punish variants and wrong artists. */
internal fun score(item: SongItem, targetTitle: String, artist: String): Int =
    scoreCandidate(item, MatchTarget(targetTitle), artist)

private fun scoreCandidate(item: SongItem, target: MatchTarget, artist: String): Int {
    if (!isMatchableKind(item)) return 0
    val title = titleScore(item.title, target)
    if (title == 0) return 0
    var score = title
    if (artist.isNotBlank()) {
        // Never return a different artist as a real match; bestMatch has a separate last-resort tier.
        if (!artistMatches(item.artist, artist)) return 0
        score += ARTIST_BONUS
    }
    score -= variantPenalty(item.title, target.full)
    score += when (item.classifiedKind) {
        ItemKind.SONG -> SONG_BONUS
        ItemKind.MUSIC_VIDEO -> MUSIC_VIDEO_BONUS
        else -> 0
    }
    return score
}
