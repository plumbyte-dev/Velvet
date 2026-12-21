package com.velvet.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Parses real M0 captures (sanitized: visitorData/signed urls stripped, see docs/API_INNERTUBE.md).
 * Fixtures: search.json, suggestions.json, player-android.json, player-web-unplayable.json, next.json.
 */
class ParsersTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun fixture(name: String): JsonObject {
        val text = requireNotNull(javaClass.getResourceAsStream("/fixtures/$name")) {
            "missing fixture $name"
        }.bufferedReader().readText()
        return json.parseToJsonElement(text) as JsonObject
    }

    @Test fun `search parses items with titles and durations`() {
        val items = parseSearch(fixture("search.json"))
        // Fixture has 31 result rows (songs/videos plus artists, playlists, singles, profiles...).
        assertTrue(items.size >= 20, "expected many search items, got ${items.size}")
        assertTrue(items.filter { it.isPlayable }.all { it.id.matches(Regex("[A-Za-z0-9_-]{11}")) })
        assertTrue(items.all { it.title.isNotBlank() })
        assertTrue(items.any { it.title.contains("Never Gonna Give You Up") })
        // Video rows carry durations; Song rows show plays instead — assert on the first playable row.
        assertEquals("4:17", items.first { it.isPlayable }.durationText)
    }

    @Test fun `search filters and cleaned artist work`() {
        val items = parseSearch(fixture("search.json"))
        assertEquals(5, filterCatalogItems(items, SearchFilter.SONGS).size)
        assertTrue(filterCatalogItems(items, SearchFilter.SONGS).all { it.typeLabel == "Song" })
        assertEquals(3, filterCatalogItems(items, SearchFilter.ALBUMS).size) // Singles in this fixture
        assertEquals(6, filterCatalogItems(items, SearchFilter.PLAYLISTS).size)
        assertTrue(filterCatalogItems(items, SearchFilter.ARTISTS).isNotEmpty())
        val song = filterCatalogItems(items, SearchFilter.SONGS).first()
        assertTrue(song.artist.isNotBlank(), "artist was blank for: ${song.subtitle}")
        assertEquals(song.artist, song.displaySubtitle)
    }

    @Test fun `browse parses trending playable songs`() {
        val items = parseBrowse(fixture("browse.json"))
        assertTrue(items.size >= 20, "expected many browse items, got ${items.size}")
        assertTrue(items.any { it.isPlayable })
        assertTrue(items.any { it.title.contains("All I Want for Christmas Is You") })
        assertTrue(items.first { it.isPlayable }.artist.isNotBlank())
    }

    @Test fun `suggestions parse to plain strings`() {
        val suggestions = parseSuggestions(fixture("suggestions.json"))
        assertTrue(suggestions.isNotEmpty())
        assertEquals("never gonna give you up", suggestions.first())
    }

    @Test fun `android player is playable with opus audio and expiry`() {
        val player = parsePlayer(fixture("player-android.json"))
        assertEquals("OK", player.status, "reason=${player.reason}")
        assertTrue(player.isPlayable)
        assertEquals(21540L, player.expiresInSeconds)
        val opus251 = player.audioFormats.single { it.itag == 251 }
        assertEquals("audio/webm; codecs=\"opus\"", opus251.mimeType)
        assertEquals("opus", opus251.codecs)
        assertEquals(3445462L, opus251.contentLength)
        assertTrue(opus251.url!!.startsWith("https://"))
        assertNotNull(player.absoluteExpiryMs(nowMs = 1_000_000L))
        assertEquals(1_000_000L + 21540L * 1000, player.absoluteExpiryMs(1_000_000L))
    }

    @Test fun `artist extraction handles segment order variants`() {
        // Live phone screenshot bug: rows showed "4:04 - Song" instead of the artist.
        val a = SongItem(id = "x", title = "t", subtitle = "4:04 \u2022 Song \u2022 Bad Bunny")
        assertEquals("Bad Bunny", a.artist)
        assertEquals("Song", a.typeLabel)
        val b = SongItem(id = "x", title = "t", subtitle = "Song \u2022 Caitlin Myers \u2022 2.8M plays")
        assertEquals("Caitlin Myers", b.artist)
        val c = SongItem(id = "x", title = "t", subtitle = "Mariah Carey \u2022 2.5B plays")
        assertEquals("Mariah Carey", c.artist)
        assertEquals("", c.typeLabel)
    }

    @Test fun `high res artwork rewrites thumbnail sizes`() {
        assertEquals(null, highResArtworkUrl(null))
        assertEquals(null, highResArtworkUrl("  "))
        assertEquals(
            "https://i.ytimg.com/vi/abc123XYZ_-/maxresdefault.jpg?sqp=xyz",
            highResArtworkUrl("https://i.ytimg.com/vi/abc123XYZ_-/hqdefault.jpg?sqp=xyz")
        )
        assertEquals(
            "https://yt3.googleusercontent.com/abc=w1000-h1000-l90-rj",
            highResArtworkUrl("https://yt3.googleusercontent.com/abc=w544-h544-l90-rj")
        )
        assertEquals(
            "https://yt3.googleusercontent.com/abc=s1000",
            highResArtworkUrl("https://yt3.googleusercontent.com/abc=s60")
        )
        assertEquals("https://example.com/a.jpg", highResArtworkUrl("https://example.com/a.jpg"))
    }

    @Test fun `format picker prefers opus and best bitrate for AUTO and HIGH, LOW saves data`() {
        val formats = parsePlayer(fixture("player-android.json")).audioFormats
        assertEquals(251, pickAudioFormat(formats)?.itag) // webm opus, best AUTO/HIGH
        assertEquals(251, pickAudioFormat(formats, quality = AudioQuality.HIGH)?.itag)
        assertEquals(599, pickAudioFormat(formats, quality = AudioQuality.LOW)?.itag) // smallest bitrate (~32k)
        assertEquals(null, pickAudioFormat(emptyList()))
        assertEquals(null, pickAudioFormat(listOf(AudioFormat(251, "audio/webm", 1, url = null))))
        // AUTO never sticks to a lower stream that an earlier LOW choice left behind.
        val custom = listOf(
            AudioFormat(249, "audio/webm; codecs=\"opus\"", 50_000, url = "https://a/249"),
            AudioFormat(251, "audio/webm; codecs=\"opus\"", 160_000, url = "https://a/251"),
            AudioFormat(140, "audio/mp4; codecs=\"mp4a.40.2\"", 130_000, url = "https://a/140"),
        )
        assertEquals(251, pickAudioFormat(custom, AudioQuality.AUTO)?.itag)
        assertEquals(249, pickAudioFormat(custom, AudioQuality.LOW)?.itag)
    }

    @Test fun `player parses video tracks and video picker prefers mp4 up to 720p`() {
        val formats = listOf(
            VideoFormat(137, "video/mp4; codecs=\"avc1.640028\"", 4_300_000, url = "https://v/137", height = 1080),
            VideoFormat(136, "video/mp4; codecs=\"avc1.4D401F\"", 1_100_000, url = "https://v/136", height = 720),
            VideoFormat(135, "video/mp4; codecs=\"avc1.4D401E\"", 600_000, url = "https://v/135", height = 480),
            VideoFormat(248, "video/webm; codecs=\"vp9\"", 2_400_000, url = "https://v/248", height = 1080),
            VideoFormat(299, "video/mp4; codecs=\"avc1\"", 5_000_000, url = null, height = 1080),
        )
        val picked = pickVideoFormat(formats)
        assertNotNull(picked)
        assertEquals(136, picked.itag)
        // Only 1080p MP4: still playable (picks a video track instead of failing).
        assertEquals(137, pickVideoFormat(formats.filter { it.itag == 137 || it.itag == 248 })?.itag)
        // No MP4 at all: falls back to another codec.
        assertEquals(248, pickVideoFormat(formats.filter { it.mimeType.startsWith("video/webm") && it.url != null })?.itag)
        assertEquals(null, pickVideoFormat(emptyList()))
        assertEquals(null, pickVideoFormat(listOf(VideoFormat(1, "video/mp4", 1, url = null))))
        // Real player response carries video tracks with plain urls for the in-player video view.
        val player = parsePlayer(fixture("player-android.json"))
        assertTrue(player.videoFormats.isNotEmpty())
        assertTrue(player.hasVideo)
        assertNotNull(pickVideoFormat(player.videoFormats))
    }

    @Test fun `web player unplayable parses reason and no formats`() {
        val player = parsePlayer(fixture("player-web-unplayable.json"))
        assertEquals("UNPLAYABLE", player.status)
        assertTrue(player.reason!!.contains("reloaded"))
        assertTrue(player.audioFormats.isEmpty())
        assertTrue(!player.isPlayable)
    }

    @Test fun `next parses queue items and selected index`() {
        val next = parseNext(fixture("next.json"))
        assertTrue(next.items.isNotEmpty())
        assertEquals("lYBUbBu4W08", next.items[next.selectedIndex.coerceAtLeast(0)].id)
        assertTrue(next.items.first().title.contains("Never Gonna Give You Up"))
        assertEquals("3:34", next.items.first().durationText)
    }
}
