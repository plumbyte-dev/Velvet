package com.velvet.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A2 album/categories fixtures (live captures 2026-12-15, sanitized): `album-browse.json`
 * (Rick Astley "Are We There Yet?") and `moods-genres.json` (FEmusic_moods_and_genres).
 */
class AlbumCategoriesTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun fixture(name: String): JsonObject {
        val text = requireNotNull(javaClass.getResourceAsStream("/fixtures/$name")) {
            "missing fixture $name"
        }.bufferedReader().readText()
        return json.parseToJsonElement(text) as JsonObject
    }

    @Test fun `album header parses title subtitle artist and artwork`() {
        val header = parseBrowseHeader(fixture("album-browse.json"))
        assertNotNull(header)
        assertEquals("Are We There Yet?", header.title)
        assertTrue(header.subtitle.contains("Album"), header.subtitle)
        assertTrue(header.subtitle.contains("2023"), header.subtitle)
        assertTrue(header.subtitle.contains("12 songs"), header.subtitle)
        assertEquals("Rick Astley", header.artistRefs.firstOrNull()?.name)
        assertTrue(header.artistRefs.first().browseId!!.startsWith("UC"))
        assertNotNull(header.thumbnailUrl)
    }

    @Test fun `album tracks are playable songs with durations`() {
        val sections = parseBrowseSections(fixture("album-browse.json"))
        val tracks = sections.flatMap { it.items }.filter { it.classifiedKind == ItemKind.SONG }
        assertEquals(12, tracks.size)
        assertTrue(tracks.all { it.isPlayable && it.isPlayableSong })
        assertEquals(194_000L, tracks.first().durationMs) // fixed-column "3:14"
        val releases = sections.firstOrNull { it.title == "Releases for you" }?.items.orEmpty()
        assertTrue(releases.isNotEmpty())
        assertTrue(
            releases.all {
                it.classifiedKind in setOf(ItemKind.ALBUM, ItemKind.SINGLE, ItemKind.EP)
            },
            releases.joinToString { "${it.title}:${it.classifiedKind}" },
        )
    }

    @Test fun `moods and genres parse into titled groups with colors and params`() {
        val groups = parseCategories(fixture("moods-genres.json"))
        assertEquals(listOf("Moods & moments", "Genres"), groups.map { it.title })
        assertEquals(11, groups[0].items.size)
        assertEquals(28, groups[1].items.size)
        val chill = groups[0].items.first()
        assertEquals("Chill", chill.title)
        assertEquals("FEmusic_moods_and_genres_category", chill.browseId)
        assertTrue(chill.params!!.startsWith("ggMP"), chill.params)
        assertNotNull(chill.colorArgb)
        assertTrue(chill.colorArgb!! > 0xFF000000L, "opaque ARGB: ${chill.colorArgb}")
        assertTrue(groups.flatMap { it.items }.all { it.browseId.startsWith("FEmusic_") })
    }
}
