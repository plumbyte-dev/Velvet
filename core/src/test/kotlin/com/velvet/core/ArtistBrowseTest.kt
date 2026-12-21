package com.velvet.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A1.1 artist-search/artist-page fixtures (live captures 2026-12-15, sanitized: visitorData and
 * tracking fields stripped): `search-artist-card.json` (query "bad bunny", top artist card) and
 * `artist-browse.json` (Rick Astley artist page). Proves the main artist card parses as an ARTIST
 * row and the artist page shelves classify (Top songs/Albums/Singles/Related).
 */
class ArtistBrowseTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun fixture(name: String): JsonObject {
        val text = requireNotNull(javaClass.getResourceAsStream("/fixtures/$name")) {
            "missing fixture $name"
        }.bufferedReader().readText()
        return json.parseToJsonElement(text) as JsonObject
    }

    @Test fun `artist top card parses as first artist row`() {
        val items = parseSearch(fixture("search-artist-card.json"))
        val card = items.first()
        assertEquals(ItemKind.ARTIST, card.classifiedKind)
        assertEquals("Bad Bunny", card.title)
        assertEquals("UCiY3z8HAGD6BlSNKVn2kSvQ", card.browseId)
        assertEquals("MUSIC_PAGE_TYPE_ARTIST", card.destinationPageType)
        assertNotNull(card.thumbnailUrl)
        // The card artist is also the first hit of the Artists filter.
        assertEquals(card.browseId, filterCatalogItems(items, SearchFilter.ARTISTS).first().browseId)
        // Card contents (top songs) still parse as playable songs after the card.
        assertTrue(items.drop(1).any { it.isPlayableSong })
    }

    @Test fun `immersive header parses wide banner and monthly audience`() {
        val header = parseBrowseHeader(fixture("artist-browse.json"))
        assertNotNull(header)
        assertEquals("Rick Astley", header.title)
        assertEquals("12.5M monthly audience", header.subtitle)
        // Widest banner entry (1080x450), not the smallest 540x225 thumb.
        assertTrue(header.thumbnailUrl!!.contains("w1080-h450"), header.thumbnailUrl)
        // The artist bio rides along with the header for the Now Playing artist card.
        val page = parseBrowsePage(fixture("artist-browse.json"))
        assertEquals(header.title, page.header?.title)
        assertTrue(page.description.contains("Richard Paul Astley"), page.description.take(80))
    }

    @Test fun `artist page shelves classify top songs albums singles related`() {
        val sections = parseBrowseSections(fixture("artist-browse.json"))
        val titles = sections.map { it.title }
        assertTrue("Top songs" in titles, "titles=$titles")
        assertTrue("Albums" in titles)
        assertTrue("Singles & EPs" in titles)
        assertTrue("Fans might also like" in titles)

        val all = sections.flatMap { it.items }
        val topSongs = sections.first { it.title == "Top songs" }.items
        assertEquals(5, topSongs.size)
        assertTrue(topSongs.all { it.classifiedKind == ItemKind.SONG && it.isPlayableSong })
        assertEquals("Never Gonna Give You Up", topSongs.first().title)

        val albums = sections.first { it.title == "Albums" }.items
        assertTrue(albums.isNotEmpty())
        assertTrue(albums.all { it.classifiedKind == ItemKind.ALBUM }, albums.joinToString { "${it.title}:${it.classifiedKind}" })
        assertTrue(albums.all { it.browseId!!.startsWith("MPREb_") })

        val singles = sections.first { it.title == "Singles & EPs" }.items
        assertTrue(singles.isNotEmpty())
        assertTrue(
            singles.all { it.classifiedKind in setOf(ItemKind.SINGLE, ItemKind.EP) },
            singles.joinToString { "${it.title}:${it.classifiedKind}:${it.subtitle}" },
        )

        val related = sections.first { it.title == "Fans might also like" }.items
        assertTrue(related.isNotEmpty())
        assertTrue(related.all { it.classifiedKind == ItemKind.ARTIST })

        // Video shelves parse as music videos and stay off music surfaces.
        val videos = sections.firstOrNull { it.title == "Videos" }?.items.orEmpty()
        assertTrue(videos.all { it.classifiedKind == ItemKind.MUSIC_VIDEO }, videos.joinToString { "${it.title}:${it.classifiedKind}" })
        assertTrue(all.none { it.classifiedKind == ItemKind.UNKNOWN })
    }
}
