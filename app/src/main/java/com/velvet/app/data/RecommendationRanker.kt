package com.velvet.app.data

import com.velvet.core.SongItem
import com.velvet.core.isReworkTitle
import com.velvet.core.rankNormalize
import com.velvet.core.songTitleKey
import com.velvet.core.weightedSampleWithoutReplacement
import kotlin.math.roundToInt
import kotlin.random.Random

/** Where a candidate came from - drives the discovery allocation and the shelf reason. */
enum class CandidateSource { FAMILIAR, RELATED, EXPERIMENTAL }

/** One candidate song plus its provenance (seed that produced it, when any). */
data class RecommendationCandidate(
    val song: SongItem,
    val source: CandidateSource,
    val seedSongId: String? = null,
    val seedArtist: String? = null,
)

data class RankedRecommendation(
    val song: SongItem,
    val source: CandidateSource,
    val reason: String?,
    val score: Double,
)

/**
 * Scores and assembles a recommendation batch from a candidate pool.
 *
 * Score = 0.45 * familiarity + 0.25 * relatedness + 0.20 * discovery + 0.10 * freshness,
 * with each component normalized by rank inside the pool (robust to outliers with sparse
 * data). Hard rules (recently played, skipped heavily, artist cap) are eligibility filters,
 * not hidden score penalties. The 60/30/10 familiar/related/experimental split is filled by
 * weighted sampling without replacement (Efraimidis-Spirakis), then interleaved.
 */
class RecommendationRanker(
    private val profile: TasteProfile,
    private val random: Random = Random.Default,
) {
    private val artistNorm = rankNormalize(profile.artistScores)
    private val songNorm = rankNormalize(profile.songScores)

    fun rank(candidates: List<RecommendationCandidate>, limit: Int): List<RankedRecommendation> {
        if (limit <= 0) return emptyList()
        val eligible = candidates
            .filter { it.song.id.isNotBlank() && it.song.isPlayable }
            // Autoplay never promotes a rework (karaoke, sped up, slowed, cover ...) unless the
            // user already knows it: a studio song must be followed by another studio track.
            .filter { it.source == CandidateSource.FAMILIAR || !isReworkTitle(it.song.title) }
            .filter { it.song.id !in profile.recentSongIds }
            .filter { it.song.id !in profile.dislikedSongIds }
            .filter { it.song.id !in profile.skipHeavySongIds }
            .distinctBy { it.song.id }
            // Same song once: a cover/re-upload by another singer never joins the same shelf.
            .distinctBy { songTitleKey(it.song.title).ifBlank { it.song.id } }
        if (eligible.isEmpty()) return emptyList()

        val scored = eligible.map { it to score(it) }
        val bySource = scored.groupBy { it.first.source }
        val pools = mutableMapOf(
            CandidateSource.FAMILIAR to bySource[CandidateSource.FAMILIAR].orEmpty().toMutableList(),
            CandidateSource.RELATED to bySource[CandidateSource.RELATED].orEmpty().toMutableList(),
            CandidateSource.EXPERIMENTAL to bySource[CandidateSource.EXPERIMENTAL].orEmpty().toMutableList(),
        )
        val familiarTarget = (limit * FAMILIAR_SHARE).roundToInt()
        val relatedTarget = (limit * RELATED_SHARE).roundToInt()
        val experimentalTarget = (limit - familiarTarget - relatedTarget).coerceAtLeast(0)

        val pickedIds = mutableSetOf<String>()
        val perArtist = mutableMapOf<String, Int>()
        val familiar = pick(pools.getValue(CandidateSource.FAMILIAR), familiarTarget, pickedIds, perArtist)
        val related = pick(pools.getValue(CandidateSource.RELATED), relatedTarget, pickedIds, perArtist)
        val experimental = pick(
            pools.getValue(CandidateSource.EXPERIMENTAL), experimentalTarget, pickedIds, perArtist
        )
        // Backfill from whatever remains so a thin pool never shortens the shelf.
        val rest = pools.values.flatten().sortedByDescending { it.second }
        val backfill = pick(rest.toMutableList(), limit, pickedIds, perArtist)

        return interleave(
            listOf(familiar, related, experimental, backfill),
            limit,
        )
    }

    /** Taste-ordered radio queue (no quotas): what to append after the current song. */
    fun rankRadio(candidates: List<SongItem>, limit: Int): List<SongItem> {
        val eligible = candidates
            .filter { it.id.isNotBlank() && it.isPlayable }
            .filter { !isReworkTitle(it.title) }
            .filter { it.id !in profile.dislikedSongIds }
            .distinctBy { it.id }
        val pool = eligible.map {
            RecommendationCandidate(it, CandidateSource.RELATED) to
                (1.0 + score(RecommendationCandidate(it, CandidateSource.RELATED)) * 4.0)
        }.toMutableList()
        val pickedIds = mutableSetOf<String>()
        val perArtist = mutableMapOf<String, Int>()
        return pick(pool, limit, pickedIds, perArtist).map { it.song }
    }

    /** Weighted sampling without replacement honouring the per-artist cap. */
    private fun pick(
        pool: MutableList<Pair<RecommendationCandidate, Double>>,
        wanted: Int,
        pickedIds: MutableSet<String>,
        perArtist: MutableMap<String, Int>,
    ): List<RankedRecommendation> {
        val out = mutableListOf<RankedRecommendation>()
        pool.removeAll { it.first.song.id in pickedIds }
        while (out.size < wanted && pool.isNotEmpty()) {
            val candidate = weightedSampleWithoutReplacement(pool, 1, random).firstOrNull() ?: break
            val candidateWeight = pool.firstOrNull { it.first.song.id == candidate.song.id }?.second ?: 0.0
            pool.removeAll { it.first.song.id == candidate.song.id }
            val artist = normalizeArtistKey(candidate.song.artist)
            if ((perArtist[artist] ?: 0) >= MAX_PER_ARTIST) continue
            perArtist[artist] = (perArtist[artist] ?: 0) + 1
            pickedIds += candidate.song.id
            out += RankedRecommendation(
                song = candidate.song,
                source = candidate.source,
                reason = reason(candidate),
                score = candidateWeight,
            )
        }
        return out
    }

    private fun score(candidate: RecommendationCandidate): Double {
        val song = candidate.song
        val artist = normalizeArtistKey(song.artist)
        val artistAffinity = artistNorm[artist] ?: 0.0
        val songAffinity = songNorm[song.id] ?: 0.0
        val familiarity = 0.6 * artistAffinity + 0.4 * songAffinity
        val relatedness = relatedness(candidate, artist)
        val discovery = 1.0 - familiarity
        // No impression data yet inside the ranker; Home's dedupe handles repeats.
        val freshness = 1.0
        return WEIGHT_FAMILIAR * familiarity +
            WEIGHT_RELATED * relatedness +
            WEIGHT_DISCOVERY * discovery +
            WEIGHT_FRESHNESS * freshness
    }

    private fun relatedness(candidate: RecommendationCandidate, artist: String): Double {
        if (profile.artistScores.containsKey(artist)) {
            return 0.8 + 0.2 * (artistNorm[artist] ?: 0.0)
        }
        val coPlayed = profile.coPlay[candidate.song.id].orEmpty()
        if (coPlayed.isEmpty()) return 0.0
        val overlap = coPlayed.count { it in profile.recentSongIds }
        return (overlap.toDouble() / coPlayed.size).coerceIn(0.0, 1.0)
    }

    private fun reason(candidate: RecommendationCandidate): String? = when (candidate.source) {
        CandidateSource.FAMILIAR ->
            candidate.seedArtist?.let { "More from $it" } ?: "Because you play it"
        CandidateSource.RELATED ->
            candidate.seedArtist?.let { "Because you listened to $it" }
                ?: profile.topArtist?.let { "Because you like $it" }
        CandidateSource.EXPERIMENTAL -> "New for you"
    }

    /** Round-robin with a 60/30/10-shaped pattern so the mixed shelf doesn't front-load. */
    private fun interleave(
        groups: List<List<RankedRecommendation>>,
        limit: Int,
    ): List<RankedRecommendation> {
        val queues = groups.map { it.toMutableList() }
        val pattern = listOf(0, 1, 0, 0, 1, 0, 0, 1, 0, 2)
        val out = mutableListOf<RankedRecommendation>()
        var step = 0
        while (out.size < limit && queues.any { it.isNotEmpty() }) {
            val preferred = pattern[step % pattern.size]
            step++
            // Fall back to any non-empty queue: with a thin pool (all experimental, or
            // only backfill left) the preferred group can be empty forever - the old
            // version looped here without making progress and ANR'd the main thread.
            val index = if (queues.getOrNull(preferred)?.isNotEmpty() == true) {
                preferred
            } else {
                queues.indexOfFirst { it.isNotEmpty() }
            }
            if (index < 0) break
            out += queues[index].removeAt(0)
        }
        return out
    }

    companion object {
        private const val FAMILIAR_SHARE = 0.6
        private const val RELATED_SHARE = 0.3
        private const val MAX_PER_ARTIST = 2
        private const val WEIGHT_FAMILIAR = 0.45
        private const val WEIGHT_RELATED = 0.25
        private const val WEIGHT_DISCOVERY = 0.20
        private const val WEIGHT_FRESHNESS = 0.10
    }
}
