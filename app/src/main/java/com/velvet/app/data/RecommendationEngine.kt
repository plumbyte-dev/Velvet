package com.velvet.app.data

import com.velvet.core.ItemKind
import com.velvet.core.SongItem
import com.velvet.core.Surface
import com.velvet.core.classifiedKind
import com.velvet.core.isRecommendableOn
import kotlinx.coroutines.flow.first

/** One generated "For you" batch with provenance for explanations. */
data class ForYouResult(
    val items: List<SongItem> = emptyList(),
    val reasons: Map<String, String> = emptyMap(),
    val sources: Map<String, CandidateSource> = emptyMap(),
)

/**
 * Local taste-based recommender (v2).
 *
 * Candidate generation stays cheap and network-light: liked/most-played songs are the
 * familiar pool, YouTube automix around the strongest seeds supplies related tracks, and a
 * long-tail seed's automix (restricted to unknown artists) plus the home feed supplies
 * experiments. [RecommendationRanker] decides the final order - automix never does.
 */
class RecommendationEngine(private val container: AppContainer) {

    private val tasteProfile by lazy { UserTasteProfile(container) }

    suspend fun forYou(limit: Int = 20): List<SongItem> = forYouResult(limit).items

    suspend fun forYouResult(
        limit: Int = 20,
        explore: List<SongItem> = emptyList(),
    ): ForYouResult {
        val profile = tasteProfile.compute()
        val seeds = seedSongs(profile, SEED_COUNT)
        val candidates = LinkedHashMap<String, RecommendationCandidate>()

        // Familiar: already-liked and most-played songs, shown directly.
        familiarSongs(profile).take(FAMILIAR_DIRECT).forEach { song ->
            candidates.putIfAbsent(
                song.id,
                RecommendationCandidate(
                    song = song,
                    source = CandidateSource.FAMILIAR,
                    seedArtist = song.artist.ifBlank { null },
                ),
            )
        }

        // Related: automix around the strongest seeds.
        for (seed in seeds.take(2)) {
            radio(seed.id).forEach { item ->
                if (item.id != seed.id) {
                    candidates.putIfAbsent(
                        item.id,
                        RecommendationCandidate(
                            song = item,
                            source = CandidateSource.RELATED,
                            seedSongId = seed.id,
                            seedArtist = seed.artist.ifBlank { null },
                        ),
                    )
                }
            }
        }

        // Experimental: long-tail seed radio limited to unknown artists, plus explore
        // rows (home feed) from artists the profile has never seen.
        val experimentalSeed = longTailSeed(profile)
        if (experimentalSeed != null) {
            radio(experimentalSeed.id)
                .filter { normalizeArtistKey(it.artist) !in profile.artistScores }
                .take(EXPERIMENTAL_POOL)
                .forEach { item ->
                    candidates.putIfAbsent(
                        item.id,
                        RecommendationCandidate(
                            song = item,
                            source = CandidateSource.EXPERIMENTAL,
                            seedSongId = experimentalSeed.id,
                            seedArtist = experimentalSeed.artist.ifBlank { null },
                        ),
                    )
                }
        }
        explore
            .filter { normalizeArtistKey(it.artist) !in profile.artistScores }
            .take(EXPERIMENTAL_POOL)
            .forEach { item ->
                candidates.putIfAbsent(
                    item.id,
                    RecommendationCandidate(item, CandidateSource.EXPERIMENTAL),
                )
            }

        val pool = gate(candidates.values.toList(), limit)
        val ranked = RecommendationRanker(profile).rank(pool, limit)
        logImpressions(ranked)
        return ForYouResult(
            items = ranked.map { it.song },
            reasons = ranked.mapNotNull { r -> r.reason?.let { r.song.id to it } }.toMap(),
            sources = ranked.associate { it.song.id to it.source },
        )
    }

    /** "Discover" shelf: explore rows whose artists the profile has never seen. */
    suspend fun discover(explore: List<SongItem>, limit: Int = 8): List<SongItem> {
        if (explore.isEmpty()) return emptyList()
        val profile = tasteProfile.compute()
        return explore
            .filter { it.isPlayable }
            .filter { normalizeArtistKey(it.artist) !in profile.artistScores }
            .distinctBy { normalizeArtistKey(it.artist).ifBlank { it.id } }
            .take(limit)
    }

    /** Taste-ordered radio additions for the playback queue (no quotas, artist cap kept). */
    suspend fun rankRadio(items: List<SongItem>, limit: Int = 25): List<SongItem> {
        if (items.isEmpty()) return items
        val profile = tasteProfile.compute()
        val ranked = RecommendationRanker(profile).rankRadio(items, limit)
        return ranked.ifEmpty { items }
    }

    suspend fun artistAffinity(): Map<String, Double> = tasteProfile.compute().artistScores

    suspend fun seedSongIds(limit: Int = 2): List<String> =
        seedSongs(tasteProfile.compute(), limit).map { it.id }

    private suspend fun familiarSongs(profile: TasteProfile): List<SongItem> =
        seedSongs(profile, Int.MAX_VALUE)

    private suspend fun seedSongs(profile: TasteProfile, limit: Int): List<SongItem> {
        val liked = runCatching { container.likeDao.observeLikedSongs().first() }
            .getOrDefault(emptyList())
            .map { it.toSongItem() }
        val played = profile.songScores.entries
            .sortedByDescending { it.value }
            .mapNotNull { (songId, _) -> profile.songItems[songId] }
        return (liked + played).distinctBy { it.id }.take(limit)
    }

    /** Least-loved song that still has a real listen: a different corner of the taste. */
    private fun longTailSeed(profile: TasteProfile): SongItem? =
        profile.songScores.entries
            .filter { it.value > 0.0 }
            .sortedBy { it.value }
            .mapNotNull { profile.songItems[it.key] }
            .firstOrNull { it.isPlayable && it.artist.isNotBlank() }

    private suspend fun radio(seedSongId: String): List<SongItem> =
        runCatching { container.youTube.next(seedSongId).items }.getOrDefault(emptyList())

    /** Prefer classified Songs; relax to anything non-podcast if the strict pool is too thin. */
    private fun gate(
        candidates: List<RecommendationCandidate>,
        limit: Int,
    ): List<RecommendationCandidate> {
        val strict = candidates.filter {
            it.song.isPlayable && it.song.isRecommendableOn(Surface.RADIO)
        }
        if (strict.size >= limit) return strict
        return candidates.filter {
            it.song.isPlayable && it.song.classifiedKind !in setOf(
                ItemKind.PODCAST, ItemKind.EPISODE, ItemKind.VIDEO, ItemKind.LIVE
            )
        }
    }

    private suspend fun logImpressions(items: List<RankedRecommendation>) {
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        runCatching {
            container.recommendationImpressionDao.insertAll(
                items.mapIndexed { index, item ->
                    RecommendationImpressionEntity(
                        shelf = "FOR_YOU",
                        songId = item.song.id,
                        rank = index,
                        source = item.source.name,
                        algorithmVersion = ALGORITHM_VERSION,
                        shownAtMs = now,
                    )
                }
            )
        }
    }

    companion object {
        const val ALGORITHM_VERSION = 2
        private const val SEED_COUNT = 3
        private const val FAMILIAR_DIRECT = 8
        private const val EXPERIMENTAL_POOL = 12
    }
}
