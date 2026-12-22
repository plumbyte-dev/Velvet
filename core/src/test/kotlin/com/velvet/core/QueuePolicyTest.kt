package com.velvet.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Autoplay/queue rules: no second singer's copy of a song, no reworks, same singer first. */
class QueuePolicyTest {

    private fun song(id: String, title: String, artist: String) =
        SongItem(id = id, title = title, subtitle = artist)

    @Test
    fun titleKeyIgnoresBracketsAndPunctuation() {
        assertEquals("flowers", songTitleKey("Flowers (feat. Miley)"))
        assertEquals("flowers", songTitleKey("Flowers"))
        assertEquals("don t stop", songTitleKey("Don't Stop!"))
    }

    @Test
    fun artistKeyDropsTopicSuffix() {
        assertEquals("goo goo dolls", songArtistKey("Goo Goo Dolls - Topic"))
        assertEquals("goo goo dolls", songArtistKey("Goo Goo Dolls"))
    }

    @Test
    fun detectsSameSongByAnotherArtist() {
        val original = song("a", "Iris", "Goo Goo Dolls")
        val cover = song("b", "Iris (Acoustic Cover)", "Some Singer")
        val other = song("c", "Slide", "Goo Goo Dolls")
        assertTrue(isOtherArtistVersion(original, cover))
        assertFalse(isOtherArtistVersion(original, other))
        assertFalse(isOtherArtistVersion(original, original.copy(id = "x")))
    }

    @Test
    fun reworkTitlesAreRecognized() {
        assertTrue(isReworkTitle("Iris (Karaoke Version)"))
        assertTrue(isReworkTitle("Iris (Cover by Some Singer)"))
        assertTrue(isReworkTitle("Iris - Sped Up"))
        assertTrue(isReworkTitle("Iris (Live at Wembley)"))
        assertTrue(isReworkTitle("Iris (Slowed + Reverb)"))
        assertTrue(isReworkTitle("Iris (8D Audio)"))
        assertFalse(isReworkTitle("Iris"))
        assertFalse(isReworkTitle("Live Forever"))
        assertFalse(isReworkTitle("Iris (Remastered 2011)"))
    }

    @Test
    fun queueDropsOtherSingerCopiesOfTheTappedSong() {
        val tapped = song("a", "Iris", "Goo Goo Dolls")
        val items = listOf(
            tapped,
            song("b", "Iris", "Karaoke Kings"),
            song("c", "Slide", "Goo Goo Dolls"),
            song("d", "Iris", "Goo Goo Dolls"),
        )
        val queue = items.withoutOtherArtistCopiesOf(tapped)
        assertEquals(listOf("a", "c", "d"), queue.map { it.id })
    }

    @Test
    fun radioNeverAddsCoverOrReworkAndKeepsSameSingerFirst() {
        val seed = song("seed", "Iris", "Goo Goo Dolls")
        val queued = listOf(seed, song("q1", "Slide", "Goo Goo Dolls"))
        val candidates = listOf(
            song("cover", "Iris", "Cover Singer"),
            song("karaoke", "Slide (Karaoke)", "Karaoke Band"),
            song("other", "Torn", "Natalie Imbruglia"),
            song("same1", "Black Balloon", "Goo Goo Dolls"),
            song("same2", "Name", "Goo Goo Dolls"),
            song("same3", "Broadway", "Goo Goo Dolls"),
            song("dup", "Slide", "Goo Goo Dolls"),
        )
        val picked = pickRadioAdditions(seed, queued, candidates, limit = 5, sameArtistFirst = 2)
        val ids = picked.map { it.id }
        assertFalse("cover" in ids)
        assertFalse("karaoke" in ids)
        assertFalse("dup" in ids)
        assertEquals("same1", ids.first())
        assertEquals("same2", ids[1])
        assertTrue("other" in ids)
        // Third song of the same artist stays but comes after the same-singer picks.
        assertTrue(ids.indexOf("same3") > ids.indexOf("same2"))
    }

    @Test
    fun radioRespectsLimitAndArtistCap() {
        val seed = song("seed", "Iris", "Goo Goo Dolls")
        val candidates = listOf(
            song("a1", "Song One", "Artist A"),
            song("a2", "Song Two", "Artist A"),
            song("a3", "Song Three", "Artist A"),
            song("a4", "Song Four", "Artist A"),
            song("b1", "Song Five", "Artist B"),
        )
        val picked = pickRadioAdditions(seed, listOf(seed), candidates, limit = 10, maxPerArtist = 2)
        assertEquals(2, picked.count { it.artist == "Artist A" })
        assertEquals(1, picked.count { it.artist == "Artist B" })
        assertEquals(3, picked.size)
    }
}
