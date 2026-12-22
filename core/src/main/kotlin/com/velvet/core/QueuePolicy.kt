package com.velvet.core

/**
 * Queue and autoplay rules, shared by every platform (pure Kotlin, no Android):
 *  - the same song never plays right after itself in another singer's version
 *    (cover, re-upload, karaoke, sped up, slowed, 8D, nightcore ...)
 *  - autoplay (radio) keeps the same singer first, then plays related artists
 *  - reworked versions never enter autoplay for a studio track
 * This is the Spotify-style rule: the song you chose is followed by more of that
 * artist and close matches, never by a copy of the same song by someone else.
 */

private val BRACKETS = Regex("""[\(\[\{][^\)\]\}]*[\)\]\}]""")
private val NON_ALNUM = Regex("""[^a-z0-9]+""")
private val TOPIC_SUFFIX = Regex("""\s*-\s*topic\s*$""")
private val SPACES = Regex("""\s+""")

/** Rework words that mark a different recording even without brackets ("Song sped up"). */
private val STRONG_REWORK_WORDS = listOf(
    "karaoke", "sped up", "speed up", "spedup", "slowed", "nightcore", "8d", "8d audio",
    "bass boosted", "bassboost", "lofi", "lo fi", "ai cover", "cover", "remix", "mashup",
    "instrumental", "tribute", "parody", "chopped", "screwed", "reverb",
)

/** Words that only mark a rework in brackets or after " - " ("Song (Live)", "Song - Acoustic"). */
private val SOFT_REWORK_WORDS = listOf(
    "live", "acoustic", "unplugged", "demo", "extended", "edit", "version", "ringtone",
    "tiktok", "fan made", "reaction", "lyrics", "lyric video", "visualizer", "re-recorded",
    "sped", "slowed",
)

/** Normalized title used to spot the same song under different uploads. */
fun songTitleKey(title: String): String =
    title.lowercase()
        .replace(BRACKETS, " ")
        .replace(NON_ALNUM, " ")
        .replace(SPACES, " ")
        .trim()

/** Normalized artist name ("Artist - Topic" is the same artist as "Artist"). */
fun songArtistKey(artist: String): String =
    artist.lowercase()
        .replace(TOPIC_SUFFIX, " ")
        .replace(NON_ALNUM, " ")
        .replace(SPACES, " ")
        .trim()

private fun containsPhrase(text: String, phrase: String): Boolean {
    if (phrase.isBlank()) return false
    return Regex("(^| )${Regex.escape(phrase)}( |$)").containsMatchIn(text)
}

private fun cleanText(text: String): String =
    text.lowercase().replace(NON_ALNUM, " ").replace(SPACES, " ").trim()

/**
 * True when the title marks a different recording than the plain studio track:
 * karaoke, cover, sped up, slowed, nightcore, 8D, remix, instrumental, or a bracketed /
 * trailing "(Live)", "(Acoustic)", "- Remix" aside. "Live Forever" stays an original
 * because the plain title is not a marker.
 */
fun isReworkTitle(title: String): Boolean {
    val cleaned = cleanText(title)
    if (cleaned.isBlank()) return false
    if (STRONG_REWORK_WORDS.any { containsPhrase(cleaned, it) }) return true
    val lower = title.lowercase()
    val asides = BRACKETS.findAll(lower).joinToString(" ") { it.value }
    val suffix = lower.substringAfter(" - ", "")
    val markerText = cleanText("$asides $suffix")
    return markerText.isNotBlank() && SOFT_REWORK_WORDS.any { containsPhrase(markerText, it) }
}

/** True when [a] and [b] are the same song (same title) performed by different artists. */
fun isOtherArtistVersion(a: SongItem, b: SongItem): Boolean {
    val title = songTitleKey(a.title)
    if (title.isBlank() || title != songTitleKey(b.title)) return false
    return songArtistKey(a.artist) != songArtistKey(b.artist)
}

/**
 * Remove every copy of [tapped] sung by another artist from a queue the user started from
 * [tapped]. Search rows and mixes often list a cover right after the original; the other
 * songs stay untouched.
 */
fun List<SongItem>.withoutOtherArtistCopiesOf(tapped: SongItem?): List<SongItem> {
    if (tapped == null) return this
    return filter { it.id == tapped.id || !isOtherArtistVersion(tapped, it) }
}

/**
 * Pick autoplay additions for [seed] from a radio/automix pool, given everything already in
 * the [queued] list:
 *  - never the seed itself, a repeat of a queued song, or another singer's copy of one
 *  - never a rework (karaoke, cover, sped up, slowed, live, remix ...)
 *  - up to [sameArtistFirst] other songs of the seed artist come first, so the next song
 *    keeps the singer
 *  - the rest keep their incoming (taste-ranked) order, with at most [maxPerArtist] per artist
 */
fun pickRadioAdditions(
    seed: SongItem?,
    queued: List<SongItem>,
    candidates: List<SongItem>,
    limit: Int,
    sameArtistFirst: Int = 2,
    maxPerArtist: Int = 3,
): List<SongItem> {
    if (limit <= 0) return emptyList()
    val seenIds = queued.mapTo(mutableSetOf()) { it.id }
    val seenTitles = queued.mapTo(mutableSetOf()) { songTitleKey(it.title) }.apply { remove("") }
    if (seed != null) {
        seenIds += seed.id
        songTitleKey(seed.title).takeIf { it.isNotBlank() }?.let { seenTitles += it }
    }
    val seedArtist = seed?.let { songArtistKey(it.artist) }.orEmpty()
    val perArtist = mutableMapOf<String, Int>()
    val fresh = mutableListOf<SongItem>()
    for (candidate in candidates) {
        if (!candidate.isPlayable || candidate.id in seenIds) continue
        if (isReworkTitle(candidate.title)) continue
        val titleKey = songTitleKey(candidate.title)
        if (titleKey.isNotBlank() && titleKey in seenTitles) continue
        val artistKey = songArtistKey(candidate.artist)
        if ((perArtist[artistKey] ?: 0) >= maxPerArtist) continue
        seenIds += candidate.id
        if (titleKey.isNotBlank()) seenTitles += titleKey
        perArtist[artistKey] = (perArtist[artistKey] ?: 0) + 1
        fresh += candidate
    }
    val sameArtist = if (sameArtistFirst > 0 && seedArtist.isNotBlank()) {
        fresh.filter { songArtistKey(it.artist) == seedArtist }.take(sameArtistFirst)
    } else {
        emptyList()
    }
    val firstIds = sameArtist.mapTo(mutableSetOf()) { it.id }
    return (sameArtist + fresh.filter { it.id !in firstIds }).take(limit)
}
