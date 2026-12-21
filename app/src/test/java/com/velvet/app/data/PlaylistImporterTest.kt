package com.velvet.app.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure link detection + Spotify embed parsing (network/innertube parts are phone-tested). */
class PlaylistImporterTest {

    @Test
    fun detectsSupportedServicesFromLinks() {
        assertEquals(
            ImportService.DEEZER,
            detectService("https://www.deezer.com/en/playlist/16104253863?utm_source=share"),
        )
        assertEquals(
            ImportService.SPOTIFY,
            detectService("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123"),
        )
        assertEquals(
            ImportService.SPOTIFY,
            detectService("https://open.spotify.com/intl-de/playlist/37i9dQZF1DXcBWIGoYBM5M"),
        )
        assertEquals(
            ImportService.YOUTUBE_MUSIC,
            detectService("https://music.youtube.com/playlist?list=PLabcDEF123"),
        )
        assertNull(detectService("https://example.com/playlist/123"))
        assertNull(detectService("not a link"))
    }

    @Test
    fun parsesSpotifyEmbedRows() {
        val html = """
            <html><head><title>Chill Mix - Spotify | Spotify</title></head><body>
            <ol>
              <li class="TracklistRow_trackListRow__vrAAd" data-testid="tracklist-row-0">
                <h3 class="e-text TracklistRow_title__1RtS6" data-encore-id="text">Don't Start Now</h3>
                <h4 class="e-text TracklistRow_subtitle___DhJK" data-encore-id="text">Dua Lipa</h4>
              </li>
              <li class="TracklistRow_trackListRow__vrAAd" data-testid="tracklist-row-1">
                <h3 class="e-text TracklistRow_title__1RtS6" data-encore-id="text">Rockstar &amp; Friends</h3>
                <h4 class="e-text TracklistRow_subtitle___DhJK" data-encore-id="text">
                  <span class="e-text Tag_container TracklistRow_tag__gIvj_" aria-label="Explicit">E</span>
                  Post Malone, 21 Savage
                </h4>
              </li>
            </ol></body></html>
        """.trimIndent()

        val playlist = parseSpotifyEmbed(html)

        assertEquals("Chill Mix", playlist.name)
        assertEquals(2, playlist.tracks.size)
        assertEquals(ImportedTrack("Don't Start Now", "Dua Lipa"), playlist.tracks[0])
        // Explicit badge stripped, primary artist kept.
        assertEquals(ImportedTrack("Rockstar & Friends", "Post Malone"), playlist.tracks[1])
    }

    @Test
    fun rejectsSpotifyEmbedWithoutTracks() {
        val html = "<html><head><title>Empty - Spotify | Spotify</title></head><body></body></html>"
        val error = assertFailsWith<IllegalStateException> { parseSpotifyEmbed(html) }
        assertTrue(error.message!!.contains("public", ignoreCase = true))
    }

    @Test
    fun decodesHtmlEntities() {
        assertEquals("Tom & Jerry's <best>", decodeHtmlEntities("Tom &amp; Jerry&#x27;s &lt;best&gt;"))
        assertEquals("Café", decodeHtmlEntities("Caf&#233;"))
    }

    @Test
    fun prefersStudioTrackByRightArtistOverSlowedCoverAndWrongArtist() {
        fun song(title: String, artist: String) = com.velvet.core.SongItem(
            id = "id",
            title = title,
            subtitle = artist,
            kind = com.velvet.core.ItemKind.SONG,
        )
        val target = normalizeTitle("Call Me Maybe")
        val artist = "Carly Rae Jepsen"
        val official = song("Call Me Maybe", artist)
        val slowed = song("Call Me Maybe (Slowed + Reverb)", artist)
        val cover = song("Call Me Maybe", "Random Cover Singer")
        val officialScore = score(official, target, artist)
        assertTrue(officialScore >= 6)
        assertTrue(officialScore > score(slowed, target, artist))
        assertTrue(officialScore > score(cover, target, artist))
        assertTrue(score(slowed, target, artist) < 6)
        // A title that really contains a variant word is not punished for it.
        assertTrue(variantPenalty("Live Forever", normalizeTitle("Live Forever")) == 0)
    }
}
