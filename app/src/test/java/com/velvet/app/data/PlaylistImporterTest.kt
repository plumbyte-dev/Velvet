package com.velvet.app.data

import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
        // Explicit badge stripped; every credited artist is kept so a track can be matched
        // and deduplicated by all of its artists, not only the first one.
        assertEquals(ImportedTrack("Rockstar & Friends", "Post Malone, 21 Savage"), playlist.tracks[1])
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

    private fun song(title: String, artist: String, kind: ItemKind = ItemKind.SONG) = SongItem(
        id = "id",
        title = title,
        subtitle = artist,
        kind = kind,
    )

    @Test
    fun prefersStudioTrackByRightArtistOverSlowedCoverAndWrongArtist() {
        val target = "Call Me Maybe"
        val artist = "Carly Rae Jepsen"
        val official = song("Call Me Maybe", artist)
        val slowed = song("Call Me Maybe (Slowed + Reverb)", artist)
        val cover = song("Call Me Maybe", "Random Cover Singer")
        val live = song("Call Me Maybe (Live At Capital Summertime Ball)", artist, ItemKind.MUSIC_VIDEO)
        val officialScore = score(official, target, artist)
        assertTrue(officialScore >= 20)
        assertTrue(officialScore > score(slowed, target, artist))
        assertTrue(officialScore > score(live, target, artist))
        // Same title by another artist is never a match.
        assertEquals(0, score(cover, target, artist))
        // A title that really contains a variant word is not punished for it.
        assertTrue(variantPenalty("Live Forever", normalizeTitle("Live Forever")) == 0)
    }

    @Test
    fun matchesSongOrOfficialVideoByCreditedArtist() {
        val target = "Babydoll"
        // Right artist on an official video (no audio-only song row exists for this artist).
        val video = song("Babydoll", "Dominic Fike", ItemKind.MUSIC_VIDEO)
        val wrongArtistSong = song("Babydoll", "Karaoke All Keys")
        assertTrue(score(video, target, "Dominic Fike") >= 18)
        assertEquals(0, score(wrongArtistSong, target, "Dominic Fike"))
        // Second credited artist matches: Spotify lists "Jamie Miller, Antonio Cipriano".
        assertTrue(artistMatches("Jamie Miller", "Jamie Miller, Antonio Cipriano"))
        assertTrue(artistMatches("Jamie Miller & Antonio Cipriano", "Jamie Miller, Antonio Cipriano"))
        assertFalse(artistMatches("Rhea Marlow", "KAROL G, Judeline, rusowsky"))
    }

    @Test
    fun ignoresBracketAsidesWhenComparingTitles() {
        val target = "Flower In A Hurricane (feat. Tame Impala, SZA, King Gizzard & the Lizard Wizard) " +
            "[From GTAVI: Original Score]"
        val candidate = song(
            "Flower In A Hurricane [From GTAVI: Original Score] (feat. The Lizard Wizard & King Gizzard)",
            "Justice, Tame Impala, SZA & Grand Theft Auto VI",
            ItemKind.MUSIC_VIDEO,
        )
        assertEquals(EXACT_TITLE_SCORE, titleScore(candidate.title, target))
        val artist = "Justice, Tame Impala, SZA, Grand Theft Auto VI, King Gizzard & The Lizard Wizard"
        assertTrue(score(candidate, target, artist) >= 20)
        // "Go Easy (from GTAVI: The Album)" matches the plain "Go Easy" song.
        assertEquals(EXACT_TITLE_SCORE, titleScore("Go Easy", "Go Easy (from GTAVI: The Album)"))
    }
}
