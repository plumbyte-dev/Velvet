package com.velvet.app.data

import com.velvet.core.SongItem
import com.velvet.core.recencyWeight
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Normalized artist key: all taste math uses the same casing/spacing. */
fun normalizeArtistKey(name: String): String = name.trim().lowercase()

/**
 * The user's local taste profile, derived from listening sessions plus explicit signals.
 *
 * Two channels (never summed blindly):
 *  - implicit: completion-driven session value, fast decay (14 d), saturating;
 *  - explicit: likes/follows/playlist keeps, slow decay (90-180 d).
 *
 * Two horizons: short (14 d) and long (180 d), combined 70/30 so current mood matters
 * without erasing established taste. Song/artist scores are raw; callers rank-normalize
 * inside their candidate pool.
 */
data class TasteProfile(
    val songScores: Map<String, Double> = emptyMap(),
    val artistScores: Map<String, Double> = emptyMap(),
    val recentSongIds: Set<String> = emptySet(),
    val dislikedSongIds: Set<String> = emptySet(),
    val skipHeavySongIds: Set<String> = emptySet(),
    /** songId -> other songIds heard in the same listening run (metadata-free similarity). */
    val coPlay: Map<String, Set<String>> = emptyMap(),
    /** songId -> normalized artist key. */
    val songArtists: Map<String, String> = emptyMap(),
    /** songId -> last known display item (sessions + liked songs). */
    val songItems: Map<String, SongItem> = emptyMap(),
    val topArtist: String? = null,
    val sessionCount: Int = 0,
) {
    val isEmpty: Boolean get() = songScores.isEmpty() && artistScores.isEmpty()
}

class UserTasteProfile(private val container: AppContainer) {

    suspend fun compute(nowMs: Long = System.currentTimeMillis()): TasteProfile =
        // CPU work over up to 5k sessions must not run on the caller's main thread.
        withContext(Dispatchers.Default) { computeInner(nowMs) }

    private suspend fun computeInner(nowMs: Long): TasteProfile {
        val sessions = runCatching {
            container.listeningSessionDao.since(nowMs - HISTORY_DAYS * DAY_MS)
        }.getOrDefault(emptyList())
        val likedSongs = runCatching { container.likeDao.observeLikedSongs().first() }
            .getOrDefault(emptyList())
        val likes = runCatching { container.likeDao.all() }.getOrDefault(emptyList())
        val follows = runCatching { container.followDao.all() }.getOrDefault(emptyList())
        val artists = runCatching { container.artistDao.all() }.getOrDefault(emptyList())
        val playlistEntries = runCatching { container.database.playlistDao().allEntries() }
            .getOrDefault(emptyList())

        val songScores = mutableMapOf<String, Double>()
        val artistScores = mutableMapOf<String, Double>()
        val songArtists = mutableMapOf<String, String>()
        val songItems = mutableMapOf<String, SongItem>()
        val skipCounts = mutableMapOf<String, Int>()
        val sessionCounts = mutableMapOf<String, Int>()

        for (s in sessions) {
            val ageDays = ageDays(nowMs, s.startedAtMs)
            val weight = shortLongWeight(ageDays)
            val artist = normalizeArtistKey(s.subtitle)
            if (artist.isNotBlank()) songArtists[s.songId] = artist
            songItems.putIfAbsent(
                s.songId,
                SongItem(
                    id = s.songId,
                    title = s.title,
                    subtitle = s.subtitle,
                    thumbnailUrl = s.thumbnailUrl,
                    durationMs = s.trackDurationMs.takeIf { it > 0 },
                ),
            )
            sessionCounts[s.songId] = (sessionCounts[s.songId] ?: 0) + 1
            if (s.endReason == "SKIPPED") skipCounts[s.songId] = (skipCounts[s.songId] ?: 0) + 1
            // Errors are technical failures, never taste evidence.
            if (s.endReason == "ERROR") continue
            val completion = when {
                s.trackDurationMs > 0L ->
                    (s.listenedMs.toDouble() / s.trackDurationMs).coerceIn(0.0, 1.0)
                s.listenedMs >= 30_000L -> 0.5
                else -> 0.2
            }
            var value = 4.0 * completion.pow(1.5)
            if (s.isReplay) value += 1.0
            if (s.endReason == "SKIPPED") value -= 3.0 * (1.0 - completion)
            if (value == 0.0) continue
            songScores[s.songId] = (songScores[s.songId] ?: 0.0) + weight * value
            if (artist.isNotBlank()) {
                artistScores[artist] = (artistScores[artist] ?: 0.0) + weight * value
            }
        }

        // Explicit channel: likes (slow decay).
        val likedById = likedSongs.associateBy { it.songId }
        for (like in likes) {
            val song = likedById[like.songId] ?: continue
            songItems[like.songId] = song.toSongItem()
            val weight = recencyWeight(ageDays(nowMs, like.likedAtMs), EXPLICIT_TAU_DAYS)
            songScores[like.songId] = (songScores[like.songId] ?: 0.0) + 8.0 * weight
            val artist = normalizeArtistKey(song.artistName)
            if (artist.isNotBlank()) {
                songArtists[like.songId] = artist
                artistScores[artist] = (artistScores[artist] ?: 0.0) + 4.0 * weight
            }
        }

        // Explicit channel: followed artists.
        val artistNameById = artists.associate { it.browseId to it.name }
        for (follow in follows) {
            val artist = artistNameById[follow.artistBrowseId]?.let(::normalizeArtistKey) ?: continue
            val weight = recencyWeight(ageDays(nowMs, follow.followedAtMs), FOLLOW_TAU_DAYS)
            artistScores[artist] = (artistScores[artist] ?: 0.0) + 4.0 * weight
        }

        // Weak explicit channel: songs kept in playlists (imports can be large, so capped).
        playlistEntries.groupBy { it.songId }.forEach { (songId, entries) ->
            val count = entries.size.coerceAtMost(3)
            val newest = entries.maxOf { it.addedAtMs }
            val weight = recencyWeight(ageDays(nowMs, newest), EXPLICIT_TAU_DAYS)
            songScores[songId] = (songScores[songId] ?: 0.0) + count * weight
            songArtists[songId]?.let { artist ->
                artistScores[artist] = (artistScores[artist] ?: 0.0) + count * weight
            }
        }

        val recentSongIds = sessions.sortedByDescending { it.startedAtMs }
            .take(RECENT_WINDOW).map { it.songId }.toSet()
        val skipHeavy = skipCounts.filter { (songId, skips) ->
            skips >= 2 && skips * 2 >= (sessionCounts[songId] ?: skips)
        }.keys
        val coPlay = coPlayMap(sessions)
        val topArtist = artistScores.maxByOrNull { it.value }?.key?.takeIf { artistScores.getValue(it) > 0.0 }

        return TasteProfile(
            songScores = songScores,
            artistScores = artistScores,
            recentSongIds = recentSongIds,
            skipHeavySongIds = skipHeavy,
            coPlay = coPlay,
            songArtists = songArtists,
            songItems = songItems,
            topArtist = topArtist,
            sessionCount = sessions.size,
        )
    }

    /** Group sessions into listening runs (gap <= 45 min) and build song co-play sets. */
    private fun coPlayMap(sessions: List<ListeningSessionEntity>): Map<String, Set<String>> {
        val coPlay = mutableMapOf<String, MutableSet<String>>()
        var run = mutableListOf<String>()
        var lastAt = 0L
        fun flush() {
            val unique = run.distinct()
            if (unique.size in 2..MAX_RUN) {
                for (a in unique) for (b in unique) {
                    if (a != b) coPlay.getOrPut(a) { mutableSetOf() }.add(b)
                }
            }
            run = mutableListOf()
        }
        for (s in sessions.sortedBy { it.startedAtMs }) {
            if (lastAt > 0L && s.startedAtMs - lastAt > RUN_GAP_MS) flush()
            run += s.songId
            lastAt = s.endedAtMs
        }
        flush()
        return coPlay
    }

    private fun ageDays(nowMs: Long, thenMs: Long): Double =
        ((nowMs - thenMs).coerceAtLeast(0L)) / DAY_MS.toDouble()

    private fun shortLongWeight(ageDays: Double): Double =
        0.7 * recencyWeight(ageDays, SHORT_TAU_DAYS) + 0.3 * recencyWeight(ageDays, LONG_TAU_DAYS)

    companion object {
        private const val DAY_MS = 86_400_000L
        private const val HISTORY_DAYS = 180L
        private const val SHORT_TAU_DAYS = 14.0
        private const val LONG_TAU_DAYS = 180.0
        private const val EXPLICIT_TAU_DAYS = 90.0
        private const val FOLLOW_TAU_DAYS = 180.0
        private const val RECENT_WINDOW = 80
        private const val RUN_GAP_MS = 45 * 60_000L
        private const val MAX_RUN = 12
    }
}
