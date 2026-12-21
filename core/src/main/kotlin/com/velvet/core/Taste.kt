package com.velvet.core

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/**
 * Pure math shared by listening capture and the taste-based recommender.
 * Kept in :core (no Android) so it is unit-testable on the JVM.
 */

/** Completion of a listening session in percent (0..100), or -1 when the track duration is unknown. */
fun completionPercent(listenedMs: Long, trackDurationMs: Long): Int {
    if (trackDurationMs <= 0L) return -1
    val ratio = listenedMs.toDouble() / trackDurationMs.toDouble()
    return (ratio.coerceIn(0.0, 1.0) * 100.0).toInt()
}

/** Exponential recency weight: exp(-ageDays / tauDays). Non-positive tau disables decay. */
fun recencyWeight(ageDays: Double, tauDays: Double): Double {
    if (tauDays <= 0.0) return 1.0
    return exp(-ageDays.coerceAtLeast(0.0) / tauDays)
}

/** Half-life in days for an e-fold decay constant tau: tau * ln(2). */
fun halfLifeDays(tauDays: Double): Double = tauDays * ln(2.0)

/**
 * Rank-normalize scores into [0,1] (best = 1, worst = 0), stable for ties.
 * Empty or single-entry input maps to 1.0, so a lone signal still counts fully.
 */
fun rankNormalize(scores: Map<String, Double>): Map<String, Double> {
    if (scores.isEmpty()) return emptyMap()
    if (scores.size == 1) return scores.mapValues { 1.0 }
    val ordered = scores.entries.sortedByDescending { it.value }
    val n = ordered.size
    return ordered.mapIndexed { index, entry ->
        entry.key to 1.0 - index.toDouble() / (n - 1).toDouble()
    }.toMap()
}

/**
 * Weighted random sampling without replacement (Efraimidis-Spirakis A-Res):
 * each item gets key u^(1/w) and the k largest keys are kept. Exact and O(n log n),
 * unlike the remove-and-renormalize loop. Non-positive weights are clamped to a tiny value.
 */
fun <T> weightedSampleWithoutReplacement(
    items: List<Pair<T, Double>>,
    k: Int,
    random: Random = Random.Default,
): List<T> {
    if (k <= 0 || items.isEmpty()) return emptyList()
    val keyed = items.map { (item, weight) ->
        val w = weight.coerceAtLeast(1e-9)
        val u = random.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
        item to u.pow(1.0 / w)
    }
    return keyed.sortedByDescending { it.second }.take(k).map { it.first }
}
