package com.velvet.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** A Velvet playlist carried inside a share link. */
data class SharedVelvetPlaylist(
    val name: String,
    val songs: List<SongEntity>,
)

/**
 * Shares a local Velvet playlist as one copyable link, and reads it back on another
 * phone: `velvet://playlist/<base64url(gzip(json))>`.
 *
 * The link carries the playlist name and every song's id, title, artist, artwork and
 * duration, so the other phone gets the exact same tracks without matching or a server.
 * Decoding treats the link as untrusted input: size, track count and field lengths are
 * capped; corrupt links return null.
 */
object PlaylistShare {
    const val PREFIX = "velvet://playlist/"

    private const val MAX_LINK_CHARS = 600_000
    private const val MAX_JSON_BYTES = 2_000_000
    private const val MAX_TRACKS = 500
    private const val MAX_NAME_CHARS = 200

    fun encode(name: String, songs: List<SongEntity>): String {
        val array = JSONArray()
        songs.forEach { song ->
            val obj = JSONObject()
                .put("i", song.songId)
                .put("t", song.title)
                .put("a", song.artistName)
            song.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { obj.put("u", it) }
            song.durationMs?.takeIf { it > 0 }?.let { obj.put("d", it) }
            array.put(obj)
        }
        val root = JSONObject()
            .put("v", 1)
            .put("n", name)
            .put("s", array)
        val raw = root.toString().toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(raw) }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    /** Read a Velvet playlist link, or null when [text] is not one (or is corrupt). */
    fun decode(text: String): SharedVelvetPlaylist? {
        val trimmed = text.trim()
        val start = trimmed.indexOf(PREFIX)
        if (start < 0) return null
        val token = trimmed.substring(start + PREFIX.length)
            .takeWhile { !it.isWhitespace() }
            .trim()
        if (token.isEmpty() || token.length > MAX_LINK_CHARS) return null
        val compressed = runCatching { Base64.getUrlDecoder().decode(token) }.getOrNull() ?: return null
        val raw = runCatching { gunzipBounded(compressed) }.getOrNull() ?: return null
        val root = runCatching { JSONObject(raw.toString(Charsets.UTF_8)) }.getOrNull() ?: return null
        val name = root.optString("n").trim().take(MAX_NAME_CHARS).ifBlank { "Velvet playlist" }
        val array = root.optJSONArray("s") ?: return null
        val songs = ArrayList<SongEntity>()
        val seen = HashSet<String>()
        for (index in 0 until minOf(array.length(), MAX_TRACKS)) {
            val obj = array.optJSONObject(index) ?: continue
            val songId = obj.optString("i").trim()
            val title = obj.optString("t").trim()
            if (songId.isBlank() || title.isBlank() || !seen.add(songId)) continue
            songs += SongEntity(
                songId = songId,
                title = title,
                artistName = obj.optString("a").trim(),
                thumbnailUrl = obj.optString("u").trim().takeIf { it.isNotBlank() },
                durationMs = obj.optLong("d", -1L).takeIf { it > 0 },
                updatedAtMs = 0L,
            )
        }
        return SharedVelvetPlaylist(name, songs)
    }

    /** Gunzip with a hard output cap so a crafted link cannot exhaust memory. */
    private fun gunzipBounded(compressed: ByteArray): ByteArray {
        GZIPInputStream(ByteArrayInputStream(compressed)).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_JSON_BYTES) throw IllegalStateException("Playlist link is too large.")
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }
}
