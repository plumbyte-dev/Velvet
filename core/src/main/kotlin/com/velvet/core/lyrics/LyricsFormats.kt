package com.velvet.core.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Pure parsers for the three lyrics wire formats the providers speak:
 *
 *  - LRC - plain `[mm:ss.xx]` lines, and "enhanced" LRC with `<mm:ss.xx>` word
 *    stamps in front of each word;
 *  - TTML - Apple Music's XML, what lrc.red / BiniLyrics / BetterLyrics serve;
 *  - plain text - Genius, and anything untimed.
 *
 * Everything here is unit-tested in `LyricsFormatsTest`; no network.
 */

internal val LyricsJson = Json { ignoreUnknownKeys = true; isLenient = true }

// ---------------------------------------------------------------- LRC ---

private val LRC_LINE_STAMP = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{2,3}))?]""")
private val LRC_WORD_STAMP = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{2,3}))?>""")
private val LRC_OFFSET = Regex("""\[offset:\s*([+-]?\d+)]""", RegexOption.IGNORE_CASE)

/** Last word of the final line has no next stamp to end it; give it a beat. */
private const val LRC_TAIL_MS = 800L

/**
 * Parse an LRC document. Handles the compressed form `[00:12.00][00:45.00]Chorus`
 * (one body sung at every stamp), enhanced word stamps, and the `[offset:]` tag.
 * Metadata tags (`[ar:...]`, `[ti:...]`) are ignored. Returns an empty list for
 * a document with no stamps at all - the caller falls back to plain text.
 */
fun parseLrc(raw: String): List<LyricLine> {
    val text = raw.replace("\r\n", "\n").replace('\r', '\n')
    if (text.isBlank()) return emptyList()
    val offset = LRC_OFFSET.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

    val rows = mutableListOf<Pair<Long, String>>()
    text.lineSequence().forEach { line ->
        val stamps = leadingStamps(line)
        if (stamps.isEmpty()) return@forEach
        val body = line.substring(stamps.last().range.last + 1)
        stamps.forEach { stamp -> rows += (stampMs(stamp) + offset) to body }
    }
    if (rows.isEmpty()) return emptyList()
    rows.sortBy { it.first }

    val lines = rows.mapIndexed { index, (timeMs, body) ->
        val nextLineMs = rows.getOrNull(index + 1)?.first
        lrcLine(timeMs, body, nextLineMs)
    }
    // Same stamp + same words is a duplicated chorus line, not a second line.
    return lines.distinctBy { it.timeMs to it.text }
}

private fun leadingStamps(line: String): List<MatchResult> {
    val stamps = mutableListOf<MatchResult>()
    var from = 0
    while (true) {
        val match = LRC_LINE_STAMP.find(line, from) ?: break
        // Only a run of stamps at the very start counts; a stamp inside the
        // words is text (some lyrics genuinely quote them).
        if (line.substring(from, match.range.first).isNotBlank()) break
        stamps += match
        from = match.range.last + 1
    }
    return stamps
}

private fun stampMs(match: MatchResult): Long {
    val (minutes, seconds, fraction) = match.destructured
    val fractionMs = when (fraction.length) {
        3 -> fraction.toLong()
        2 -> fraction.toLong() * 10
        1 -> fraction.toLong() * 100
        else -> 0L
    }
    return minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + fractionMs
}

private fun lrcLine(timeMs: Long, body: String, nextLineMs: Long?): LyricLine {
    val marks = LRC_WORD_STAMP.findAll(body).toList()
    val plain = decodeEntities(LRC_WORD_STAMP.replace(body, "")).trim()
    if (marks.isEmpty()) return LyricLine(timeMs, plain)

    val words = marks.mapIndexedNotNull { index, mark ->
        val start = stampMs(mark)
        val runEnd = marks.getOrNull(index + 1)?.range?.first ?: body.length
        val text = decodeEntities(body.substring(mark.range.last + 1, runEnd)).trim()
        if (text.isEmpty()) return@mapIndexedNotNull null
        val end = marks.getOrNull(index + 1)?.let(::stampMs)
            ?: nextLineMs
            ?: (start + LRC_TAIL_MS)
        LyricWord(start, maxOf(start, end), text)
    }
    if (words.isEmpty()) return LyricLine(timeMs, plain)
    return LyricLine(
        timeMs = minOf(timeMs, words.first().startMs),
        text = plain,
        words = words,
    )
}

// --------------------------------------------------------------- TTML ---

private val TTML_PARAGRAPH = Regex("""<p\b([^>]*)>(.*?)</p>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val TTML_SPAN = Regex("""<span\b([^>]*)>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val TTML_BR = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
private val TTML_TAG = Regex("""<[^>]+>""")
private val XML_ATTR = { name: String -> Regex("""\b$name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE) }

/**
 * Parse Apple-style TTML: `<p begin end>` paragraphs (lines) containing
 * `<span begin end>` words. Paragraphs without timed spans are plain
 * line-synced text; the document's `lrc:timing="Line"` shape is the same.
 * Returns empty when the document carries no paragraphs.
 */
fun parseTtml(raw: String): List<LyricLine> {
    val text = raw.replace("<![CDATA[", "").replace("]]>", "")
    val lines = TTML_PARAGRAPH.findAll(text).mapNotNull { paragraph ->
        val attrs = paragraph.groupValues[1]
        val inner = paragraph.groupValues[2]
        val begin = ttmlTime(attrs, "begin")
        val end = ttmlTime(attrs, "end")
        val lineText = xmlText(inner)
        // Leaf spans only: an outer span wrapping syllables would otherwise be
        // counted twice, once with the whole word and once per syllable.
        val spans = TTML_SPAN.findAll(inner).filterNot { it.groupValues[2].contains("<span", ignoreCase = true) }
            .mapNotNull { span ->
                val start = ttmlTime(span.groupValues[1], "begin") ?: return@mapNotNull null
                val wordEnd = ttmlTime(span.groupValues[1], "end")
                val wordText = xmlText(span.groupValues[2])
                if (wordText.isEmpty()) null else Triple(start, wordEnd, wordText)
            }.sortedBy { it.first }.toList()

        if (lineText.isEmpty() && spans.isEmpty()) return@mapNotNull null
        if (spans.isEmpty()) {
            return@mapNotNull LyricLine(begin ?: 0L, lineText, endMs = end)
        }
        val words = spans.mapIndexed { index, (start, wordEnd, wordText) ->
            LyricWord(
                startMs = start,
                endMs = maxOf(
                    start,
                    wordEnd ?: spans.getOrNull(index + 1)?.first ?: end ?: (start + LRC_TAIL_MS),
                ),
                text = wordText,
            )
        }
        LyricLine(
            timeMs = minOf(begin ?: words.first().startMs, words.first().startMs),
            text = lineText,
            words = words,
            endMs = end,
        )
    }.toList()
    return lines.sortedBy { it.timeMs }
}

private fun ttmlTime(attrs: String, name: String): Long? {
    val value = XML_ATTR(name).find(attrs)?.groupValues?.get(1) ?: return null
    return parseTimeExpression(value)
}

/**
 * TTML time expression: clock form (`hh:mm:ss.mmm`, `mm:ss.mmm`) or an offset
 * in seconds (`12.345`, optionally suffixed `s`/`ms`). Frame counts
 * (`hh:mm:ss:ff`) are approximated at 30fps - nothing in the lyrics flow uses
 * them, but a stray one shouldn't lose the whole line.
 */
internal fun parseTimeExpression(value: String): Long? {
    var v = value.trim()
    if (v.isEmpty()) return null
    if (v.endsWith("ms", ignoreCase = true)) return v.dropLast(2).trim().toDoubleOrNull()?.toLong()
    if (v.endsWith("s", ignoreCase = true)) v = v.dropLast(1).trim()
    val parts = v.split(':')
    return when (parts.size) {
        1 -> v.toDoubleOrNull()?.let { (it * 1000).toLong() }
        2 -> {
            val minutes = parts[0].toLongOrNull() ?: return null
            val seconds = parts[1].toDoubleOrNull() ?: return null
            minutes * 60_000 + (seconds * 1000).toLong()
        }
        3 -> {
            val hours = parts[0].toLongOrNull() ?: return null
            val minutes = parts[1].toLongOrNull() ?: return null
            val seconds = parts[2].toDoubleOrNull() ?: return null
            hours * 3_600_000 + minutes * 60_000 + (seconds * 1000).toLong()
        }
        4 -> {
            val hours = parts[0].toLongOrNull() ?: return null
            val minutes = parts[1].toLongOrNull() ?: return null
            val seconds = parts[2].toLongOrNull() ?: return null
            val frames = parts[3].toLongOrNull() ?: return null
            hours * 3_600_000 + minutes * 60_000 + seconds * 1_000 + frames * 1000 / 30
        }
        else -> null
    }
}

/** Text of an XML fragment: breaks become spaces, tags drop out, entities decode. */
private fun xmlText(raw: String): String = decodeEntities(
    TTML_TAG.replace(TTML_BR.replace(raw, " "), "")
).replace(Regex("""\s+"""), " ").trim()

// -------------------------------------------------------- plain / any ---

/** Untimed lyrics: one line per entry, all stamped zero (manual scrolling). */
fun parsePlainLyrics(raw: String): List<LyricLine> = raw.replace("\r\n", "\n").split('\n')
    .map { decodeEntities(it).trim() }
    .filter { it.isNotEmpty() }
    .map { LyricLine(0L, it) }

/**
 * A provider answer of unknown shape: JSON-wrapped, TTML, LRC or plain text.
 * Null when there is nothing usable in it.
 */
fun parseLyricsDocument(raw: String): List<LyricLine>? {
    val content = unwrapLyricsJson(raw) ?: return null
    if (content.isBlank()) return null
    val lines = when {
        content.contains(Regex("""<tt(?:\s|>)""", RegexOption.IGNORE_CASE)) ||
            content.contains("http://www.w3.org/ns/ttml", ignoreCase = true) ||
            // A bare TTML fragment ("<p begin=...>") comes back from some hosts.
            content.contains(Regex("""<p\b[^>]*\bbegin\s*=""", RegexOption.IGNORE_CASE)) -> parseTtml(content)
        content.trimStart().startsWith("<") -> emptyList() // an HTML error page, not lyrics
        else -> parseLrc(content).ifEmpty { parsePlainLyrics(content) }
    }
    val cleaned = lines.dropWhile { it.isGap }.dropLastWhile { it.isGap }
    return cleaned.takeIf { list -> list.any { it.text.isNotBlank() } }
}

/** Providers wrap the same lyric string in one or two JSON envelopes; peel them. */
internal fun unwrapLyricsJson(raw: String): String? {
    var value = raw.removePrefix("\uFEFF").trim()
    if (value.startsWith("```")) {
        val body = value.lineSequence().drop(1).toList()
        value = (if (body.lastOrNull()?.trim() == "```") body.dropLast(1) else body)
            .joinToString("\n").trim()
    }
    if (value.isEmpty()) return null
    val element = runCatching { LyricsJson.parseToJsonElement(value) }.getOrNull() ?: return value
    return extractDocument(element)?.trim()?.takeIf { it.isNotEmpty() }
}

private val DOCUMENT_KEYS = listOf(
    "ttml", "ttmlContent", "lyrics", "lrc", "content", "text",
    "syncedLyrics", "plainLyrics", "lyric", "words", "data", "result", "response",
)

private fun extractDocument(element: JsonElement): String? = when (element) {
    is JsonPrimitive -> if (element.isString) {
        val text = element.content.trim()
        val nested = runCatching { LyricsJson.parseToJsonElement(text) }.getOrNull()
        if (nested != null && nested !is JsonPrimitive) extractDocument(nested) else text
    } else {
        null
    }
    is JsonArray -> element.firstNotNullOfOrNull(::extractDocument)
    is JsonObject -> DOCUMENT_KEYS.firstNotNullOfOrNull { key -> element[key]?.let(::extractDocument) }
    else -> null
}

// ------------------------------------------------------------ entities ---

/** XML/HTML entities, numeric ones included (they carry most apostrophes). */
fun decodeEntities(text: String): String {
    if ('&' !in text) return text
    return text
        .replace(Regex("""&#x([0-9a-fA-F]+);""")) { codePoint(it.groupValues[1], 16) }
        .replace(Regex("""&#(\d+);""")) { codePoint(it.groupValues[1], 10) }
        .replace("&apos;", "'")
        .replace("&quot;", "\"")
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        // Last, so "&amp;#x27;" does not decode twice into an apostrophe.
        .replace("&amp;", "&")
}

private fun codePoint(digits: String, radix: Int): String {
    val value = digits.toIntOrNull(radix) ?: return "&#$digits;"
    if (!Character.isValidCodePoint(value)) return "&#$digits;"
    return String(Character.toChars(value))
}
