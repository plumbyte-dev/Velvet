package com.velvet.core.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections

/**
 * Where the player gets its lyrics.
 *
 * Every enabled provider is asked at the same time, and their answers are
 * taken in [LyricsSource] priority order: the loop awaits them one at a time
 * in that sequence, so a lower-priority source finishing first never
 * preempts one still pending ahead of it. Asked one after another instead, a
 * miss on each source would cost its own round trip before the next was even
 * tried.
 *
 * A word-synced answer wins outright. Failing that, a line-synced one is
 * taken from the highest-priority source that had it - better a whole line
 * lighting up in sync than nothing. Plain text is only used when nothing timed
 * answered, since a plain result arriving first must not shadow a synced one
 * further down the order.
 *
 * Answers are cached per recording (video id), misses included for a short
 * while so reopening the player doesn't hammer every provider again.
 */
class LyricsRepository(
    /** YouTube Music's own lyrics, keyed on the exact video; supplied by the app. */
    private val youTubeLyrics: (suspend (String) -> List<LyricLine>?)? = null,
) {

    private data class Entry(val result: LyricsResult?, val atMs: Long)

    private val cache = Collections.synchronizedMap(
        object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
                size > CACHE_SIZE
        },
    )

    /**
     * Lyrics for [query], or null when nobody has them. [order] is the
     * provider priority; a source missing from it is not contacted at all.
     * Cancelling the caller (skipping to the next song) cancels every
     * outstanding provider request.
     */
    suspend fun lyrics(
        query: LyricsQuery,
        order: List<LyricsSource> = LyricsSource.entries,
    ): LyricsResult? = coroutineScope {
        val cached = cache[query.key]
        if (cached != null && (cached.result != null || System.currentTimeMillis() - cached.atMs < MISS_TTL_MS)) {
            return@coroutineScope cached.result
        }

        val jobs = order.distinct().map { source ->
            source to async(Dispatchers.IO) {
                withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                    runCatching { fetch(source, query) }.getOrNull()?.takeIf { it.isNotEmpty() }
                }?.let { LyricsResult(source, it) }
            }
        }

        var lineSynced: LyricsResult? = null
        var plain: LyricsResult? = null
        try {
            for ((source, job) in jobs) {
                // Once something timed answered, only sources that can still
                // do better (word timing) are worth waiting on - and only for
                // a short grace, so a slow host can't hold the panel hostage.
                if (lineSynced != null && !source.wordSynced) continue
                val result = if (lineSynced != null) {
                    withTimeoutOrNull(WORD_SYNC_GRACE_MS) { job.await() }
                } else {
                    job.await()
                } ?: continue
                when {
                    result.isWordSynced -> {
                        remember(query, result)
                        return@coroutineScope result
                    }
                    result.isTimed -> if (lineSynced == null) lineSynced = result
                    plain == null -> plain = result
                }
            }
            val best = lineSynced ?: plain
            remember(query, best)
            best
        } finally {
            jobs.forEach { (_, job) -> job.cancel() }
        }
    }

    /** Drop the stored answer for [query] (a "try again" after a miss). */
    fun evict(query: LyricsQuery) {
        cache.remove(query.key)
    }

    private fun remember(query: LyricsQuery, result: LyricsResult?) {
        cache[query.key] = Entry(result, System.currentTimeMillis())
    }

    private suspend fun fetch(source: LyricsSource, query: LyricsQuery): List<LyricLine>? = when (source) {
        LyricsSource.YOUTUBE_MUSIC -> youTubeLyrics?.invoke(query.videoId)
        LyricsSource.LRC_RED -> lrcRedLyrics(query)
        LyricsSource.BINI_LYRICS -> biniLyricsLyrics(query)
        LyricsSource.BETTER_LYRICS -> betterLyricsLyrics(query)
        LyricsSource.LYRICS_PLUS -> lyricsPlusLyrics(query)
        LyricsSource.UNISON -> unisonLyrics(query)
        LyricsSource.LRCLIB -> lrcLibLyrics(query)
        LyricsSource.KUGOU -> kugouLyrics(query)
        LyricsSource.MEGALOBIZ -> megalobizLyrics(query)
        LyricsSource.GENIUS -> geniusLyrics(query)
    }?.takeUnless(::isInstrumentalNotice)

    private companion object {
        const val CACHE_SIZE = 64
        const val PROVIDER_TIMEOUT_MS = 9_000L
        const val MISS_TTL_MS = 2 * 60_000L

        /** How long a timed answer waits for a word-timed one before it is shown. */
        const val WORD_SYNC_GRACE_MS = 2_500L
    }
}
