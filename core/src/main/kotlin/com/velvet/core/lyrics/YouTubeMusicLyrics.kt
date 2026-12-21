package com.velvet.core.lyrics

import com.velvet.core.InnerTube
import com.velvet.core.YouTubeClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private val YOUTUBE_ID = Regex("""[A-Za-z0-9_-]{11}""")

/**
 * Lyrics from YouTube Music's own Lyrics tab for the exact playing video
 * (the BitChord technique): ask `next` for the song, find the tab named
 * "Lyrics", then browse its endpoint.
 *
 * The web client is answered with the plain description shelf even when the
 * track has timed lyrics; the mobile client gets `timedLyricsData`, a
 * line-stamped payload with a start and end per line. Ask as the phone first,
 * then fall back to whatever the web client has - the plain shelf is still
 * better than no lyrics, and it is what an untimed track has anyway.
 */
internal suspend fun fetchYouTubeMusicLyrics(
    innerTube: InnerTube,
    videoId: String,
    visitorData: String?,
): List<LyricLine>? {
    if (!YOUTUBE_ID.matches(videoId)) return null
    val next = runCatching {
        innerTube.post(
            YouTubeClient.WEB_REMIX,
            "next",
            buildJsonObject {
                put("context", innerTube.context(YouTubeClient.WEB_REMIX, visitorData))
                put("videoId", videoId)
            },
        )
    }.getOrNull() ?: return null

    val tab = next.objectsNamed("tabRenderer").firstOrNull { tab ->
        tab.youtubeStrings().any { it.equals("Lyrics", ignoreCase = true) }
    } ?: return null
    val endpoint = tab.objectsNamed("browseEndpoint").firstOrNull() ?: return null
    val browseId = endpoint.string("browseId") ?: return null
    val params = endpoint.string("params")

    for (client in listOf(YouTubeClient.ANDROID_MUSIC_LYRICS, YouTubeClient.WEB_REMIX)) {
        val page = runCatching {
            innerTube.post(
                client,
                "browse",
                buildJsonObject {
                    put("context", innerTube.context(client, visitorData))
                    put("browseId", browseId)
                    if (params != null) put("params", params)
                },
            )
        }.getOrNull() ?: continue
        timedLyrics(page)?.let { return it }
        plainLyrics(page)?.let { return it }
    }
    return null
}

/** The timed payload, where the track has one: [start, end] per line. */
internal fun timedLyrics(page: JsonObject): List<LyricLine>? {
    val data = findArray(page, "timedLyricsData") ?: return null
    return data.mapNotNull { element ->
        val line = element as? JsonObject ?: return@mapNotNull null
        val text = line.string("lyricLine")?.trim().orEmpty()
        if (text.isEmpty()) return@mapNotNull null
        val cue = line["cueRange"] as? JsonObject
        val start = cue?.string("startTimeMilliseconds")?.toLongOrNull() ?: return@mapNotNull null
        val end = cue?.string("endTimeMilliseconds")?.toLongOrNull()
        LyricLine(start, text, endMs = end)
    }.sortedBy { it.timeMs }.takeIf { it.isNotEmpty() }
}

/** The untimed description shelf the web client gets. */
internal fun plainLyrics(page: JsonObject): List<LyricLine>? {
    val shelf = page.objectsNamed("musicDescriptionShelfRenderer").firstOrNull() ?: return null
    val text = shelf["description"]?.youtubeStrings()?.joinToString("").orEmpty().trim()
    if (text.isEmpty()) return null
    return parsePlainLyrics(text)
}

// --- small JSON walkers (the responses are big; only these fields matter) ---

internal fun JsonElement.objectsNamed(name: String): Sequence<JsonObject> = sequence {
    when (this@objectsNamed) {
        is JsonObject -> for ((key, value) in this@objectsNamed) {
            if (key == name && value is JsonObject) yield(value)
            yieldAll(value.objectsNamed(name))
        }
        is JsonArray -> for (value in this@objectsNamed) yieldAll(value.objectsNamed(name))
        else -> Unit
    }
}

internal fun findArray(element: JsonElement, name: String): JsonArray? = when (element) {
    is JsonObject -> (element[name] as? JsonArray) ?: element.values.firstNotNullOfOrNull { findArray(it, name) }
    is JsonArray -> element.firstNotNullOfOrNull { findArray(it, name) }
    else -> null
}

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** Every text a YouTube element carries, in document order. */
internal fun JsonElement.youtubeStrings(): List<String> = when (this) {
    is JsonPrimitive -> contentOrNull?.let(::listOf).orEmpty()
    is JsonArray -> flatMap { it.youtubeStrings() }
    is JsonObject -> {
        val direct = string("text") ?: string("simpleText")
        direct?.let(::listOf) ?: values.flatMap { it.youtubeStrings() }
    }
}
