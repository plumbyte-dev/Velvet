package com.velvet.core

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TasteTest {

    @Test
    fun `completion uses listened over track duration`() {
        assertEquals(50, completionPercent(listenedMs = 90_000, trackDurationMs = 180_000))
        assertEquals(100, completionPercent(listenedMs = 200_000, trackDurationMs = 180_000))
        assertEquals(0, completionPercent(listenedMs = 0, trackDurationMs = 180_000))
        assertEquals(-1, completionPercent(listenedMs = 30_000, trackDurationMs = 0))
    }

    @Test
    fun `recency halves at one half-life`() {
        assertEquals(1.0, recencyWeight(ageDays = 0.0, tauDays = 14.0), absoluteTolerance = 1e-9)
        val h = halfLifeDays(14.0)
        assertEquals(0.5, recencyWeight(ageDays = h, tauDays = 14.0), absoluteTolerance = 1e-9)
        assertTrue(recencyWeight(ageDays = 30.0, tauDays = 14.0) <
            recencyWeight(ageDays = 3.0, tauDays = 14.0))
    }

    @Test
    fun `rank normalization maps best to one and worst to zero`() {
        val n = rankNormalize(mapOf("a" to 10.0, "b" to 5.0, "c" to 1.0))
        assertEquals(1.0, n.getValue("a"), absoluteTolerance = 1e-9)
        assertEquals(0.5, n.getValue("b"), absoluteTolerance = 1e-9)
        assertEquals(0.0, n.getValue("c"), absoluteTolerance = 1e-9)
        assertEquals(mapOf("only" to 1.0), rankNormalize(mapOf("only" to 42.0)))
        assertTrue(rankNormalize(emptyMap()).isEmpty())
    }

    @Test
    fun `weighted sampling never repeats and respects the count`() {
        val pool = (1..50).map { it to (it.toDouble() / 50.0) }
        repeat(20) { round ->
            val picked = weightedSampleWithoutReplacement(pool, 10, Random(round))
            assertEquals(10, picked.size)
            assertEquals(10, picked.toSet().size)
            assertTrue(picked.all { it in 1..50 })
        }
    }

    @Test
    fun `weighted sampling favours heavy items`() {
        val pool = listOf("heavy" to 100.0, "light" to 0.001)
        var heavyWins = 0
        repeat(100) { seed ->
            val picked = weightedSampleWithoutReplacement(pool, 1, Random(seed))
            if (picked.first() == "heavy") heavyWins++
        }
        assertTrue(heavyWins >= 98, "heavy item should almost always win, won $heavyWins")
    }

    @Test
    fun `weighted sampling handles degenerate input`() {
        assertTrue(weightedSampleWithoutReplacement(emptyList<Pair<Int, Double>>(), 5).isEmpty())
        assertTrue(weightedSampleWithoutReplacement(listOf(1 to 1.0), 0).isEmpty())
        val zero = weightedSampleWithoutReplacement(listOf("a" to 0.0, "b" to 0.0), 2, Random(1))
        assertEquals(setOf("a", "b"), zero.toSet())
        assertTrue(abs(zero.size - 2) == 0)
    }
}
