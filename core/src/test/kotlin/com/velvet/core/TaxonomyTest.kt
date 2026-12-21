package com.velvet.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A1 taxonomy tests against real sanitized captures (search.json/browse.json) plus one clearly
 * synthetic fixture (taxonomy-synthetic.json) for kinds the live captures lacked (Album, EP,
 * official music video, Live). Proves non-music rows are excluded from default surfaces.
 */
class TaxonomyTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun fixture(name: String): JsonObject {
        val text = requireNotNull(javaClass.getResourceAsStream("/fixtures/$name")) {
            "missing fixture $name"
        }.bufferedReader().readText()
        return json.parseToJsonElement(text) as JsonObject
    }

    @Test fun `search fixture classifies every kind`() {
        val items = parseSearch(fixture("search.json"))
        assertEquals(31, items.size)
        val byKind = items.groupBy { it.classifiedKind }
        assertEquals(5, byKind[ItemKind.SONG]?.size, "ATV Song rows")
        assertEquals(6, byKind[ItemKind.VIDEO]?.size, "UGC/OFFICIAL_SOURCE video rows")
        assertEquals(3, byKind[ItemKind.EPISODE]?.size)
        assertEquals(5, byKind[ItemKind.ARTIST]?.size, "2 artists + 3 profiles")
        assertEquals(6, byKind[ItemKind.PLAYLIST]?.size)
        assertEquals(3, byKind[ItemKind.SINGLE]?.size)
        assertEquals(3, byKind[ItemKind.PODCAST]?.size)
        assertEquals(null, byKind[ItemKind.UNKNOWN])
    }

    @Test fun `default surfaces show songs only - non-music excluded`() {
        val items = parseSearch(fixture("search.json"))
        for (surface in listOf(Surface.HOME, Surface.QUICK_PICKS, Surface.SEARCH_ALL, Surface.RADIO)) {
            val visible = items.recommendableOn(surface)
            assertEquals(5, visible.size, "$surface")
            assertTrue(visible.all { it.classifiedKind == ItemKind.SONG && it.isPlayableSong }, "$surface")
        }
        // Search tabs keep catalogue rows; podcast/episode/video rows stay hidden even there.
        val tab = items.recommendableOn(Surface.SEARCH_TAB)
        assertEquals(5 + 5 + 6 + 3, tab.size)
        assertTrue(tab.none {
            it.classifiedKind in setOf(ItemKind.VIDEO, ItemKind.PODCAST, ItemKind.EPISODE, ItemKind.LIVE, ItemKind.MUSIC_VIDEO)
        })
        assertEquals(5, filterCatalogItems(items, SearchFilter.ALL).size)
        assertEquals(5, filterCatalogItems(items, SearchFilter.SONGS).size)
        assertEquals(3, filterCatalogItems(items, SearchFilter.ALBUMS).size)
        assertFalse(items.first { it.classifiedKind == ItemKind.VIDEO }.isPlayableSong)
    }

    @Test fun `search rows capture durationMs and artist refs`() {
        val items = parseSearch(fixture("search.json"))
        val video = items.first()
        assertEquals("4:17", video.durationText)
        assertEquals(257_000L, video.durationMs)
        val song = items.first { it.classifiedKind == ItemKind.SONG }
        assertEquals("Caitlin Myers", song.artistRefs.firstOrNull()?.name)
        assertTrue(song.artistRefs.first().browseId!!.startsWith("UC"))
        assertEquals("Caitlin Myers", song.artist)
    }

    @Test fun `browse sections preserve shelf titles and song signals`() {
        val sections = parseBrowseSections(fixture("browse.json"))
        assertEquals(listOf("Song mixes", "Trending songs for you"), sections.map { it.title })
        assertEquals(listOf(20, 9), sections.map { it.items.size })
        val all = sections.flatMap { it.items }
        assertTrue(all.all { it.sectionTitle != null })
        assertTrue(all.all { it.classifiedKind == ItemKind.SONG })
        assertEquals(29, all.recommendableOn(Surface.HOME).size)
        // First row: linked artist + album (third column) captured.
        val first = all.first()
        assertEquals("SHEAN", first.artistRefs.firstOrNull()?.name)
        assertEquals("ako ang bagyo", first.albumRef?.title)
        assertTrue(first.albumRef!!.browseId!!.startsWith("MPREb_"))
        // Explicit catches on real rows.
        val explicit = all.filter { it.isExplicit }
        assertTrue(explicit.isNotEmpty())
        assertTrue(explicit.all { it.badges.any { b -> b.contains("EXPLICIT") } })
        assertTrue(all.first { it.title == "Ain't In LA" }.isExplicit)
    }

    @Test fun `synthetic fixture covers album ep music-video live`() {
        val items = parseSearch(fixture("taxonomy-synthetic.json"))
        assertEquals(4, items.size)
        val byKind = items.associateBy { it.title }
        assertEquals(ItemKind.ALBUM, byKind["Synthetic Album"]!!.classifiedKind)
        assertEquals("MPREb_syntheticAlbum", byKind["Synthetic Album"]!!.browseId)
        assertEquals(ItemKind.EP, byKind["Synthetic EP"]!!.classifiedKind)
        assertEquals(ItemKind.MUSIC_VIDEO, byKind["Synthetic Official Video"]!!.classifiedKind)
        assertEquals("MUSIC_VIDEO_TYPE_OMV", byKind["Synthetic Official Video"]!!.musicVideoType)
        // Live badge beats the UGC mvType on the same row.
        assertEquals(ItemKind.LIVE, byKind["Synthetic Live Stream"]!!.classifiedKind)
        assertTrue(items.all { it.sectionTitle == "Synthetic shelf" })
        // None of the four is recommendable on a music surface; album/ep are search-tab catalogue rows.
        assertTrue(items.recommendableOn(Surface.HOME).isEmpty())
        assertEquals(
            setOf(ItemKind.ALBUM, ItemKind.EP),
            items.recommendableOn(Surface.SEARCH_TAB).map { it.classifiedKind }.toSet(),
        )
    }

    @Test fun `classifier fallbacks for manually built items`() {
        // Room/DataStore-style item: only a Song-labelled subtitle survives.
        val stored = SongItem(id = "abc123XYZ_-", title = "t", subtitle = "Song \u2022 Some Artist")
        assertEquals(ItemKind.SONG, stored.classifiedKind)
        assertTrue(stored.isPlayableSong)
        // No videoId => not playable even when classified as a song.
        assertFalse(SongItem(id = "", title = "t", subtitle = "Song \u2022 Some Artist").isPlayableSong)
        // Podcast episode destination prefix.
        val episode = SongItem(id = "", title = "t", subtitle = "Episode \u2022 today", browseId = "MPEDxyz")
        assertEquals(ItemKind.EPISODE, episode.classifiedKind)
        assertFalse(episode.isRecommendableOn(Surface.SEARCH_TAB))
        // Live by label.
        assertEquals(
            ItemKind.LIVE,
            SongItem(id = "abc123XYZ_-", title = "t", subtitle = "Live \u2022 Some Artist").classifiedKind,
        )
        // Explicit music-video signal.
        assertEquals(
            ItemKind.MUSIC_VIDEO,
            SongItem(
                id = "abc123XYZ_-", title = "t", subtitle = "Some Artist",
                musicVideoType = "MUSIC_VIDEO_TYPE_OMV",
            ).classifiedKind,
        )
        // Unknown stays hidden everywhere.
        val unknown = SongItem(id = "", title = "t")
        assertEquals(ItemKind.UNKNOWN, unknown.classifiedKind)
        assertFalse(unknown.isRecommendableOn(Surface.SEARCH_TAB))
        assertNotNull(unknown)
    }

    @Test fun `next items capture artist and album refs and classify as songs`() {
        val next = parseNext(fixture("next.json"))
        val item = next.items.first()
        assertEquals(214_000L, item.durationMs)
        assertEquals(ItemKind.SONG, item.classifiedKind)
        assertEquals("Rick Astley", item.artistRefs.firstOrNull()?.name)
        assertNotNull(item.albumRef, "album run in longBylineText")
    }
}
