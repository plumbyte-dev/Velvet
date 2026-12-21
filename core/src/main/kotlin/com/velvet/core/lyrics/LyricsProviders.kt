package com.velvet.core.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import kotlin.math.abs

/**
 * The name-matching lyric databases, one function each, all returning
 * [LyricLine]s or null. The repository races them and takes the highest
 * priority answer, so each one only has to do its own lookup honestly.
 */

// ------------------------------------------------ shared name matching ---

private val BRACKETED = Regex("""[(\\[][^)\\]]*[)\\]]""")
private val COMBINING = Regex("""\p{Mn}+""")
private val WHITESPACE = Regex("""\s+""")
private val NON_ALNUM = Regex("""[^\p{L}\p{N}]+""")
private val ARTIST_SEPARATORS = Regex(
    """\s*(?:,|&|;|/|\s+and\s+|\s+x\s+|\s+with\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*""",
    RegexOption.IGNORE_CASE,
)

/** Accent-free, lower case, letters and digits only: "ROSÉ" matches "rose". */
private fun String.matchKey(): String = Normalizer.normalize(this, Normalizer.Form.NFD)
    .replace(COMBINING, "")
    .lowercase(Locale.ROOT)
    .replace(WHITESPACE, " ")
    .trim()

/** "Song (Live) - 2011 Remaster" -> "song". Brackets and " - " suffixes are baggage. */
internal fun String.lyricsTitleCore(): String =
    BRACKETED.replace(this, " ").substringBefore(" - ").matchKey().ifBlank { matchKey() }

/** The words in a title's brackets that name a different recording, not a different label. */
internal fun String.lyricsVersionWords(): Set<String> {
    val extras = BRACKETED.findAll(this).joinToString(" ") { it.value } + " " + substringAfter(" - ", "")
    return extras.matchKey().split(' ').filter { it in VERSION_WORDS }.toSet()
}

internal fun String.lyricsArtists(): Set<String> =
    ARTIST_SEPARATORS.split(this).map { it.matchKey() }.filter { it.isNotEmpty() }.toSet()

/**
 * Whether a database hit is this recording rather than merely this song name.
 * Every test is a requirement: a miss just lets the next source answer, while
 * the wrong words scrolling under the right song is not recoverable.
 */
internal fun sameRecording(
    query: LyricsQuery,
    hitTitle: String?,
    hitArtist: String?,
    hitDurationSeconds: Double?,
    toleranceSeconds: Double = 4.0,
): Boolean {
    if (hitTitle.isNullOrBlank()) return false
    if (hitTitle.lyricsTitleCore() != query.title.lyricsTitleCore()) return false
    if (hitTitle.lyricsVersionWords() != query.title.lyricsVersionWords()) return false
    val wanted = query.artist.lyricsArtists()
    val found = hitArtist.orEmpty().lyricsArtists()
    if (wanted.isNotEmpty() && found.isNotEmpty() && wanted.intersect(found).isEmpty()) return false
    val seconds = query.durationMs / 1000.0
    if (query.durationMs > 0 && hitDurationSeconds != null && hitDurationSeconds > 0 &&
        abs(hitDurationSeconds - seconds) > toleranceSeconds
    ) {
        return false
    }
    return true
}

/** Closest in length to what is playing - the tie-breaker between valid hits. */
internal fun durationDistance(query: LyricsQuery, hitDurationSeconds: Double?): Double =
    if (query.durationMs > 0 && hitDurationSeconds != null) {
        abs(hitDurationSeconds - query.durationMs / 1000.0)
    } else {
        0.0
    }

/** YouTube titles carry credits and packaging labels; databases index the song name. */
internal fun String.lyricsSearchTitle(): String =
    replace(CREDIT_NOISE, " ")
        .replace(CREDIT_TAIL, " ")
        .replace(WHITESPACE, " ")
        .trim()
        .ifBlank { this }

/** "Artist - Topic" is YouTube's auto-generated channel, not the artist. */
internal fun String.lyricsSearchArtist(): String =
    removeSuffix(" - Topic").trim().ifBlank { this }

private val CREDIT_NOISE = Regex(
    """\s*[(\[]\s*(?:feat|ft|featuring|with|official|lyric|video|audio|visuali[sz]er|m/v|mv|hd|hq|4k|full song)[^)\]]*[)\]]""",
    RegexOption.IGNORE_CASE,
)
private val CREDIT_TAIL = Regex("""\s+(?:feat|ft|featuring)\.?\s+.*$""", RegexOption.IGNORE_CASE)

/** Bracket words that make it a different recording rather than a different release. */
private val VERSION_WORDS = setOf(
    "live", "remix", "remixed", "mix", "acoustic", "unplugged", "instrumental",
    "karaoke", "cappella", "acapella", "demo", "edit", "version", "cover",
    "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "extended",
)

// -------------------------------------------------------- LRCLIB ---

/**
 * LRCLIB - free, key-less, community-maintained, always line-synced at best.
 * Exact `get` keyed on title + artist + duration first, then the fuzzy
 * `search` (YouTube titles carry "(From ...)" noise the exact endpoint won't
 * match), preferring the hit closest in length.
 */
internal suspend fun lrcLibLyrics(query: LyricsQuery): List<LyricLine>? {
    val title = query.title.lyricsSearchTitle()
    val artist = query.artist.lyricsSearchArtist()
    val seconds = (query.durationMs / 1000).takeIf { it > 0 }

    val exact = LyricsHttp.get(
        lyricsUrl(
            "https://lrclib.net/api/get",
            "track_name" to title,
            "artist_name" to artist,
            "duration" to seconds?.toString(),
        )
    )
    if (exact != null) {
        val synced = (LyricsJson.parseToJsonElement(exact) as? JsonObject)?.string("syncedLyrics")
        if (!synced.isNullOrBlank()) parseLrc(synced).takeIf { it.isNotEmpty() }?.let { return it }
    }

    val body = LyricsHttp.get(
        lyricsUrl("https://lrclib.net/api/search", "track_name" to title, "artist_name" to artist)
    ) ?: return null
    val hits = LyricsJson.parseToJsonElement(body) as? JsonArray ?: return null
    val wantedSeconds = (seconds ?: 0).toDouble()
    val best = hits.mapNotNull { it as? JsonObject }
        .filter { !it.string("syncedLyrics").isNullOrBlank() }
        .minByOrNull { abs((it.num("duration") ?: 0.0) - wantedSeconds) }
    return best?.string("syncedLyrics")?.let(::parseLrc)?.takeIf { it.isNotEmpty() }
}

// -------------------------------------------------------- lrc.red ---

private val ISRC = Regex("""[A-Z]{2}[A-Z0-9]{3}\d{7}""")

/**
 * lrc.red - Apple Music TTML filed by ISRC, so a hit is the recording itself
 * and cannot be the wrong edit. Its free-text search ranks a live cut above
 * the song, so hits are matched rather than trusted in order.
 */
internal suspend fun lrcRedLyrics(query: LyricsQuery): List<LyricLine>? {
    val body = LyricsHttp.get(
        lyricsUrl("https://lrc.red/search.json", "q" to "${query.title} ${query.artist}".trim())
    ) ?: return null
    val hits = (LyricsJson.parseToJsonElement(body) as? JsonObject)?.get("hits") as? JsonArray
        ?: return null
    val best = hits.mapNotNull { it as? JsonObject }
        .filter { hit ->
            sameRecording(query, hit.string("title"), hit.string("artist"), hit.num("duration"))
        }
        .minByOrNull { durationDistance(query, it.num("duration")) }
        ?: return null
    val isrc = best.string("isrc")?.trim()?.uppercase(Locale.ROOT) ?: return null
    if (!ISRC.matches(isrc)) return null
    val document = LyricsHttp.get("https://lrc.red/s/$isrc.ttml") ?: return null
    return parseTtml(document).takeIf { it.isNotEmpty() }
}

// --------------------------------------------------- BiniLyrics ---

/**
 * BiniLyrics - the same Apple TTML catalogue as lrc.red, but with a matcher
 * that answers to the recording (it reports an ISRC), which is why it can
 * find tracks the other hosts miss outside the English catalogue.
 */
internal suspend fun biniLyricsLyrics(query: LyricsQuery): List<LyricLine>? {
    val seconds = (query.durationMs / 1000).takeIf { it > 0 }
    val body = LyricsHttp.get(
        lyricsUrl(
            "https://lyrics-api.binimum.org/",
            "track" to query.title.lyricsSearchTitle(),
            "artist" to query.artist.lyricsSearchArtist(),
            "duration" to seconds?.toString(),
            "album" to query.album,
        )
    ) ?: return null
    val results = (LyricsJson.parseToJsonElement(body) as? JsonObject)?.get("results") as? JsonArray
        ?: return null
    val best = results.mapNotNull { it as? JsonObject }
        .filter { hit ->
            sameRecording(
                query,
                hit.string("track_name"),
                hit.string("artist_name"),
                hit.num("duration"),
            )
        }
        .minByOrNull { durationDistance(query, it.num("duration")) }
        ?: return null
    val url = best.string("lyricsUrl")?.takeIf { it.isNotBlank() } ?: return null
    val document = LyricsHttp.get(url) ?: return null
    return parseTtml(document).takeIf { it.isNotEmpty() }
}

// --------------------------------------------------- BetterLyrics ---

/**
 * BetterLyrics - Apple TTML (word-timed) from the backend behind the YouTube
 * Music browser extension. One key-less call, no track-id lookup.
 */
internal suspend fun betterLyricsLyrics(query: LyricsQuery): List<LyricLine>? {
    val seconds = (query.durationMs / 1000).takeIf { it > 0 }
    val body = LyricsHttp.get(
        lyricsUrl(
            "https://lyrics-api.boidu.dev/getLyrics",
            "s" to query.title.lyricsSearchTitle(),
            "a" to query.artist.lyricsSearchArtist(),
            "d" to seconds?.toString(),
            "al" to query.album,
        )
    ) ?: return null
    return parseLyricsDocument(body)
}

// --------------------------------------------------- LyricsPlus ---

private val LYRICS_PLUS_MIRRORS = listOf(
    "https://lyricsplus.prjktla.my.id",
    "https://lyricsplus.atomix.one",
    "https://lyricsplus.binimum.org",
    "https://lyricsplus.prjktla.workers.dev",
    "https://lyricsplus-seven.vercel.app",
    "https://lyrics-plus-backend.vercel.app",
)

@Volatile private var lyricsPlusLastGood: String? = null

/**
 * LyricsPlus - the YouLy+ backend, aggregating Apple/QQ/Musixmatch with the
 * finest-grained timing of the lot. Hosted on volunteer mirrors that come and
 * go, so every mirror is asked at once and the first real answer wins; the
 * winner is remembered for the next track.
 */
internal suspend fun lyricsPlusLyrics(query: LyricsQuery): List<LyricLine>? {
    val hosts = lyricsPlusLastGood?.let { good -> listOf(good) + LYRICS_PLUS_MIRRORS.filterNot { it == good } }
        ?: LYRICS_PLUS_MIRRORS
    val seconds = (query.durationMs / 1000).takeIf { it > 0 }
    return channelFlow {
        hosts.forEach { host ->
            launch(Dispatchers.IO) {
                val body = LyricsHttp.get(
                    lyricsUrl(
                        "$host/v2/lyrics/get",
                        "title" to query.title.lyricsSearchTitle(),
                        "artist" to query.artist.lyricsSearchArtist(),
                        "duration" to seconds?.toString(),
                        "album" to query.album,
                    )
                )
                val lines = body?.let(::parseLyricsPlus)
                if (!lines.isNullOrEmpty()) {
                    lyricsPlusLastGood = host
                    send(lines)
                }
            }
        }
    }.firstOrNull()
}

private fun parseLyricsPlus(body: String): List<LyricLine>? {
    val root = runCatching { LyricsJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
    val rows = root["lyrics"] as? JsonArray ?: return null
    return rows.mapNotNull { row ->
        val line = row as? JsonObject ?: return@mapNotNull null
        val start = line.num("time")?.toLong() ?: return@mapNotNull null
        val syllabus = line["syllabus"] as? JsonArray
        val words = syllabus.orEmpty().mapNotNull { s ->
            val syllable = s as? JsonObject ?: return@mapNotNull null
            val time = syllable.num("time")?.toLong() ?: return@mapNotNull null
            val text = syllable.string("text") ?: return@mapNotNull null
            LyricWord(time, time + (syllable.num("duration")?.toLong() ?: 0L), text)
        }
        val text = line.string("text")?.trim().orEmpty()
        when {
            words.isNotEmpty() -> LyricLine(
                timeMs = minOf(start, words.first().startMs),
                text = text.ifEmpty { words.joinToString("") { it.text }.trim() },
                words = words,
            )
            text.isNotEmpty() -> LyricLine(
                timeMs = start,
                text = text,
                endMs = line.num("duration")?.takeIf { it > 0 }?.let { start + it.toLong() },
            )
            else -> null
        }
    }.sortedBy { it.timeMs }.takeIf { it.isNotEmpty() }
}

// -------------------------------------------------------- Unison ---

/**
 * Unison - listener-contributed. Thin and uneven, but occasionally the only
 * place a track exists. It says which shape each entry is: TTML, LRC or plain.
 */
internal suspend fun unisonLyrics(query: LyricsQuery): List<LyricLine>? {
    val seconds = (query.durationMs / 1000).takeIf { it > 0 }
    val body = LyricsHttp.get(
        lyricsUrl(
            "https://unison.boidu.dev/lyrics",
            "song" to query.title.lyricsSearchTitle(),
            "artist" to query.artist.lyricsSearchArtist(),
            "duration" to seconds?.toString(),
            "album" to query.album,
        )
    ) ?: return null
    val root = runCatching { LyricsJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
    if (root.string("success") == "false") return null
    val data = root["data"] as? JsonObject ?: root
    val text = data.string("lyrics")?.takeIf { it.isNotBlank() } ?: return null
    if (data.string("syncType")?.equals("plain", ignoreCase = true) == true) {
        return parsePlainLyrics(text).takeIf { it.isNotEmpty() }
    }
    val isTtml = data.string("format")?.equals("ttml", ignoreCase = true) == true
    val lines = if (isTtml) parseTtml(text) else parseLrc(text)
    return lines.ifEmpty { parsePlainLyrics(text) }.takeIf { it.isNotEmpty() }
}

// -------------------------------------------------------- KuGou ---

/**
 * KuGou - a Chinese catalogue that also carries a lot of English and Hindi
 * tracks the Apple hosts don't. Three chained calls: find the song's hash,
 * find lyric candidates for it, download the winner. Search by keyword alone
 * is the fallback for whatever the hash route misses.
 */
internal suspend fun kugouLyrics(query: LyricsQuery): List<LyricLine>? {
    val keyword = buildString {
        append(query.title.replace(BRACKETED, "").trim())
        append(" - ")
        append(query.artist.replace(BRACKETED, "").trim())
        if (!query.album.isNullOrBlank()) append(' ').append(query.album)
    }
    val seconds = (query.durationMs / 1000).toInt()

    val hashes = kugouSongHashes(keyword, seconds)
    var candidate = hashes?.firstNotNullOfOrNull { hash -> kugouLyricCandidates(hash = hash)?.firstOrNull() }
    if (candidate == null) candidate = kugouLyricCandidates(keyword = keyword, seconds = seconds)?.firstOrNull()
    candidate ?: return null

    val content = kugouDownload(candidate) ?: return null
    if (isInstrumentalNotice(content)) return null
    val cleaned = content.stripKugouCredits(query.artist)
    return parseLrc(cleaned).takeIf { it.isNotEmpty() }
}

/**
 * KuGou's lyric files open and close with uncredited lines - the track credit
 * ("Artist - Album"), songwriter, composer - that carry a real timestamp and
 * would otherwise be sung as the first and last lines. Cut "label: value"
 * lines from either end, and a leading "artist - album" credit, within the
 * first/last 30 lines so a lyric that happens to contain a colon deep in the
 * song is left alone.
 */
private fun String.stripKugouCredits(artist: String): String {
    val stamped = Regex("""\[\d{2}:\d{2}[.:]\d{2,3}].*""")
    val lines = lineSequence().filter { stamped.matches(it.trim()) }.toMutableList()
    if (lines.isEmpty()) return this
    val credit = Regex(""".+][^\[]+[:：].+""")
    val artistKey = artist.substringBefore(',').substringBefore('&').trim()

    fun isHeadCredit(line: String): Boolean {
        val body = line.substringAfter(']').trim()
        if (credit.matches(line)) return true
        return artistKey.isNotBlank() && " - " in body && body.contains(artistKey, ignoreCase = true)
    }

    val headLimit = minOf(30, lines.lastIndex)
    var headCut = 0
    while (headCut < headLimit && isHeadCredit(lines[headCut])) headCut++
    val body = lines.drop(headCut)
    val tailLimit = minOf(30, body.lastIndex)
    var tailCut = 0
    while (tailCut < tailLimit && credit.matches(body[body.lastIndex - tailCut])) tailCut++
    return body.dropLast(tailCut).joinToString("\n")
}

private data class KugouCandidate(val id: String, val accessKey: String)

private suspend fun kugouSongHashes(keyword: String, seconds: Int): List<String>? {
    val body = LyricsHttp.get(
        lyricsUrl(
            "https://mobileservice.kugou.com/api/v3/search/song",
            "version" to "9108",
            "plat" to "0",
            "pagesize" to "8",
            "showtype" to "0",
            "keyword" to keyword,
        )
    ) ?: return null
    val root = runCatching { LyricsJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
    val info = ((root["data"] as? JsonObject)?.get("info") as? JsonArray) ?: return null
    return info.mapNotNull { it as? JsonObject }
        .filter { item ->
            val duration = item.num("duration")?.toInt() ?: -1
            seconds <= 0 || abs(duration - seconds) <= 8
        }
        .sortedBy { abs((it.num("duration")?.toInt() ?: 0) - seconds) }
        .mapNotNull { it.string("hash") }
}

private suspend fun kugouLyricCandidates(
    hash: String? = null,
    keyword: String? = null,
    seconds: Int = -1,
): List<KugouCandidate>? {
    val base = "https://lyrics.kugou.com/search"
    val url = when {
        hash != null -> lyricsUrl(base, "ver" to "1", "man" to "yes", "client" to "pc", "hash" to hash)
        keyword != null -> lyricsUrl(
            base,
            "ver" to "1",
            "man" to "yes",
            "client" to "pc",
            "keyword" to keyword,
            "duration" to (seconds * 1000).takeIf { seconds > 0 }?.toString(),
        )
        else -> return null
    }
    val body = LyricsHttp.get(url) ?: return null
    val root = runCatching { LyricsJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
    val candidates = root["candidates"] as? JsonArray ?: return null
    return candidates.mapNotNull { it as? JsonObject }.mapNotNull { c ->
        val id = c.string("id") ?: return@mapNotNull null
        val key = c.string("accesskey") ?: return@mapNotNull null
        KugouCandidate(id, key)
    }
}

private suspend fun kugouDownload(candidate: KugouCandidate): String? {
    val body = LyricsHttp.get(
        lyricsUrl(
            "https://lyrics.kugou.com/download",
            "fmt" to "lrc",
            "charset" to "utf8",
            "client" to "pc",
            "ver" to "1",
            "id" to candidate.id,
            "accesskey" to candidate.accessKey,
        )
    ) ?: return null
    val content = (runCatching { LyricsJson.parseToJsonElement(body) as? JsonObject }.getOrNull())
        ?.string("content") ?: return null
    return runCatching { String(Base64.getDecoder().decode(content), Charsets.UTF_8) }.getOrNull()
}

/** A song with no words gets a stamped "pure music, please enjoy" - that is no lyrics. */
internal fun isInstrumentalNotice(text: String): Boolean {
    val lines = text.lineSequence()
        .map { it.replace(Regex("""\[\d{2}:\d{2}\.\d{2,3}]"""), "").trim() }
        .filter { it.isNotEmpty() }
        .toList()
    return lines.isNotEmpty() && lines.all { Regex("""纯音乐.*欣赏""").containsMatchIn(it) }
}

/** The same notice once parsed, from whichever source relays KuGou's or QQ's catalogue. */
internal fun isInstrumentalNotice(lines: List<LyricLine>): Boolean {
    val sung = lines.map { it.text.trim() }.filter { it.isNotEmpty() }
    return sung.isNotEmpty() && sung.all { Regex("""纯音乐.*欣赏""").containsMatchIn(it) }
}

// ------------------------------------------------------- helpers ---

private fun JsonObject.num(key: String): Double? = string(key)?.toDoubleOrNull()
