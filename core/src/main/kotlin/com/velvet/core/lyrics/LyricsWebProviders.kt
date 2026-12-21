package com.velvet.core.lyrics

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.Locale

/**
 * The two web-scraped providers. Both are last resorts: they carry a huge
 * catalogue but no timing (Genius is plain text, Megalobiz community LRC),
 * so the repository only falls through to them when nothing timed answered.
 */

// ----------------------------------------------------- Megalobiz ---

/**
 * Megalobiz - community-made LRC. Search the site, follow the first LRC
 * download link, then lift the lyric block out of the page.
 */
internal suspend fun megalobizLyrics(query: LyricsQuery): List<LyricLine>? {
    val search = LyricsHttp.get(
        lyricsUrl("https://www.megalobiz.com/searchall", "qry" to "${query.artist} ${query.title}".trim()),
        accept = "text/html",
    ) ?: return null
    val path = Regex("""href=["'](/lrc/maker/download/[^"']+)["']""", RegexOption.IGNORE_CASE)
        .find(search)?.groupValues?.get(1) ?: return null
    val page = LyricsHttp.get(
        "https://www.megalobiz.com" + path.replace("&amp;", "&"),
        accept = "text/html",
    ) ?: return null
    val raw = Regex(
        """id=["']lrc_[^"']*_details["'][^>]*>(.*?)</span>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    ).find(page)?.groupValues?.get(1) ?: return null
    val lrc = raw
        .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("""<[^>]+>"""), "")
    return parseLrc(decodeEntities(lrc)).takeIf { lines -> lines.any { it.text.isNotBlank() } }
}

// -------------------------------------------------------- Genius ---

/**
 * Genius - plain-text web scraper, the very last resort. The open multi-search
 * endpoint needs no key; the song page is then parsed for its
 * `data-lyrics-container` blocks, keeping section headers like "[Chorus]".
 *
 * Sent as "Velvet" rather than as a browser: Genius sits behind Cloudflare, and a
 * browser-claiming agent without the matching TLS fingerprint is what gets
 * challenged.
 */
internal suspend fun geniusLyrics(query: LyricsQuery): List<LyricLine>? {
    val searchBody = LyricsHttp.get(
        lyricsUrl("https://genius.com/api/search/multi", "q" to "${query.artist} ${query.title}".trim())
    ) ?: return null
    val root = runCatching { LyricsJson.parseToJsonElement(searchBody) as? JsonObject }.getOrNull()
        ?: return null
    val sections = ((root["response"] as? JsonObject)?.get("sections") as? JsonArray) ?: return null
    val songSection = sections.mapNotNull { it as? JsonObject }
        .firstOrNull { it.string("type") == "song" } ?: return null
    val hits = songSection["hits"] as? JsonArray ?: return null
    val best = hits.mapNotNull { ((it as? JsonObject)?.get("result") as? JsonObject) }
        .mapNotNull { candidate ->
            val score = candidate.geniusScore(query)
            if (score > 0) candidate to score else null
        }
        .maxByOrNull { it.second }?.first ?: return null
    val url = best.string("url") ?: return null

    val html = LyricsHttp.get(url, accept = "text/html") ?: return null
    // Prefer the first container: the others are translations and credits,
    // whose navigation text would otherwise be sung as lyrics. Fall back to
    // joining them all only when the first one yields nothing.
    val blocks = Regex(
        """<div[^>]*data-lyrics-container=["']true["'][^>]*>(.*?)</div>""",
        RegexOption.DOT_MATCHES_ALL,
    ).findAll(html).map { it.groupValues[1] }.toList().ifEmpty {
        listOf(
            Regex("""<div[^>]*class=["'][^"']*\blyrics\b[^"']*["'][^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
                .find(html)?.groupValues?.get(1).orEmpty()
        )
    }
    blocks.firstNotNullOfOrNull(::geniusLines)?.let { return it }
    return geniusLines(blocks.joinToString("\n"))
}

/** HTML of one Genius lyrics block -> plain lyric lines, or null when empty. */
private fun geniusLines(html: String): List<LyricLine>? {
    if (html.isBlank()) return null
    val text = decodeEntities(
        html
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), "")
    )
    val cleaned = text
        .replace('\u00A0', ' ')
        .replace('\u200B', ' ')
        .replace(Regex("""\d*You might also like""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\d*Embed\s*$""", RegexOption.IGNORE_CASE), "")
        .lineSequence()
        // Header/navigation leftovers Genius fans into the container.
        .filterNot { it.trim().let { line -> line.startsWith("Translations") || line in GENIUS_JUNK } }
        .joinToString("\n")
        .trim()
    return parsePlainLyrics(cleaned).takeIf { it.isNotEmpty() }
}

/** Standalone labels that only ever come from the page chrome, never a lyric. */
private val GENIUS_JUNK = setOf(
    "English", "Deutsch", "Español", "Français", "Português", "Türkçe", "Italiano",
    "Polish", "Russian", "Greek", "Hebrew", "Japanese", "Korean", "Chinese",
)

/**
 * How well a Genius search result fits the playing track; <= 0 means no.
 * Exact title beats a containment match, and a matching artist adds on top.
 * Translations, instrumentals and tracklist pages are pushed down.
 */
private fun JsonObject.geniusScore(query: LyricsQuery): Int {
    val title = string("title")?.lowercase(Locale.ROOT) ?: return -1
    val artist = string("artist_names")?.lowercase(Locale.ROOT).orEmpty()
    val wantedTitle = query.title.lyricsSearchTitle().lowercase(Locale.ROOT)
    val wantedArtist = query.artist.lyricsSearchArtist().lowercase(Locale.ROOT)
    if (wantedTitle.isBlank()) return -1

    var score = when {
        title == wantedTitle -> 50
        title.contains(wantedTitle) || wantedTitle.contains(title) -> 25
        else -> return -1
    }
    if (wantedArtist.isNotBlank() && artist.isNotBlank()) {
        score += when {
            artist == wantedArtist -> 40
            artist.contains(wantedArtist) || wantedArtist.contains(artist) -> 20
            else -> return -1
        }
    }
    val path = string("path").orEmpty().lowercase(Locale.ROOT)
    if ("translation" in path) score -= 30
    if ("instrumental" in path) score -= 40
    if ("tracklist" in path || "album-art" in path) score -= 50
    return score
}
