package com.velvet.app.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure Velvet playlist share-link encode/decode (no Android or network). */
class PlaylistShareTest {

    private fun song(id: String, title: String, artist: String) = SongEntity(
        songId = id,
        title = title,
        artistName = artist,
        thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
        durationMs = 210_000L,
        updatedAtMs = 1L,
    )

    @Test
    fun roundTripsNameAndEverySongWithArtist() {
        val songs = listOf(
            song("abc123", "Don't Start Now", "Dua Lipa"),
            song("def456", "Rockstar & Friends", "Post Malone, 21 Savage"),
            SongEntity(
                songId = "ghi789",
                title = "No Artwork",
                artistName = "Someone",
                thumbnailUrl = null,
                durationMs = null,
                updatedAtMs = 0L,
            ),
        )
        val link = PlaylistShare.encode("Chill Mix", songs)
        assertTrue(link.startsWith(PlaylistShare.PREFIX))
        val decoded = assertNotNull(PlaylistShare.decode(link))
        assertEquals("Chill Mix", decoded.name)
        assertEquals(3, decoded.songs.size)
        assertEquals(songs[0].songId, decoded.songs[0].songId)
        assertEquals(songs[0].title, decoded.songs[0].title)
        assertEquals("Post Malone, 21 Savage", decoded.songs[1].artistName)
        assertEquals("https://i.ytimg.com/vi/abc123/hqdefault.jpg", decoded.songs[0].thumbnailUrl)
        assertEquals(210_000L, decoded.songs[0].durationMs)
        assertNull(decoded.songs[2].thumbnailUrl)
        assertNull(decoded.songs[2].durationMs)
    }

    @Test
    fun acceptsLinkPastedWithSurroundingText() {
        val link = PlaylistShare.encode("Mix", listOf(song("a", "Title", "Artist")))
        val pasted = "Listen to this: $link\nSent from Velvet"
        val decoded = assertNotNull(PlaylistShare.decode(pasted))
        assertEquals("Mix", decoded.name)
        assertEquals(1, decoded.songs.size)
    }

    @Test
    fun rejectsNonVelvetAndCorruptLinks() {
        assertNull(PlaylistShare.decode("https://open.spotify.com/playlist/abc"))
        assertNull(PlaylistShare.decode("velvet://playlist/"))
        assertNull(PlaylistShare.decode("velvet://playlist/not-base64!!!"))
        assertNull(PlaylistShare.decode("velvet://playlist/YWJjZGVm"))
    }

    @Test
    fun skipsBlankAndDuplicateSongIds() {
        val raw = org.json.JSONObject()
            .put("v", 1)
            .put("n", "Test")
            .put(
                "s",
                org.json.JSONArray()
                    .put(org.json.JSONObject().put("i", "one").put("t", "Song").put("a", "Artist"))
                    .put(org.json.JSONObject().put("i", "one").put("t", "Copy").put("a", "Artist"))
                    .put(org.json.JSONObject().put("i", "").put("t", "Blank id").put("a", "Artist"))
                    .put(org.json.JSONObject().put("i", "two").put("t", "").put("a", "Artist"))
                    .put(org.json.JSONObject().put("i", "three").put("t", "Third").put("a", "Artist")),
            )
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(out).use { it.write(raw.toString().toByteArray()) }
        val link = PlaylistShare.PREFIX +
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
        val decoded = assertNotNull(PlaylistShare.decode(link))
        assertEquals(listOf("one", "three"), decoded.songs.map { it.songId })
    }
}
