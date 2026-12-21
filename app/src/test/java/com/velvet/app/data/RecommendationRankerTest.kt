package com.velvet.app.data

import com.velvet.core.SongItem
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression cover for the ranker assembly. The first test reproduces the ANR bug:
 * with a single-source pool the interleave pattern never reached the backfill queue,
 * so the main thread looped forever.
 */
class RecommendationRankerTest {

    private fun song(id: String, artist: String) =
        SongItem(id = id, title = "Title $id", subtitle = artist)

    @Test(timeout = 5_000)
    fun `single-source pool still fills the shelf`() {
        val candidates = (1..30).map {
            RecommendationCandidate(song("s$it", "Artist ${it % 15}"), CandidateSource.EXPERIMENTAL)
        }
        val ranked = RecommendationRanker(TasteProfile()).rank(candidates, 20)
        assertEquals(20, ranked.size)
        assertEquals(20, ranked.map { it.song.id }.toSet().size)
        assertTrue(ranked.groupBy { it.song.artist }.values.all { it.size <= 2 })
    }

    @Test(timeout = 5_000)
    fun `mixed pool respects the artist cap`() {
        val candidates = buildList {
            (1..40).forEach {
                add(RecommendationCandidate(song("f$it", "Fam ${it % 15}"), CandidateSource.FAMILIAR))
            }
            (1..40).forEach {
                add(RecommendationCandidate(song("r$it", "Rel ${it % 15}"), CandidateSource.RELATED))
            }
            (1..40).forEach {
                add(RecommendationCandidate(song("e$it", "Exp ${it % 15}"), CandidateSource.EXPERIMENTAL))
            }
        }
        val ranked = RecommendationRanker(TasteProfile()).rank(candidates, 20)
        assertEquals(20, ranked.size)
        assertTrue(ranked.groupBy { it.song.artist }.values.all { it.size <= 2 })
    }

    @Test(timeout = 5_000)
    fun `recently played songs are excluded`() {
        val profile = TasteProfile(recentSongIds = setOf("a"))
        val candidates = listOf(
            RecommendationCandidate(song("a", "X"), CandidateSource.RELATED),
            RecommendationCandidate(song("b", "Y"), CandidateSource.RELATED),
        )
        val ranked = RecommendationRanker(profile).rank(candidates, 10)
        assertEquals(listOf("b"), ranked.map { it.song.id })
    }
}
