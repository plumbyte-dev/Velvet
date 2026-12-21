package com.velvet.app.ui.home

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pager balancing: the last page must never be a lonely single item when avoidable. */
class HomePagingTest {

    private fun sizes(pages: List<List<Int>>) = pages.map { it.size }

    @Test
    fun `seven tiles over six per page balance to four and three`() {
        assertEquals(listOf(4, 3), sizes(balancedPages((1..7).toList(), 6)))
    }

    @Test
    fun `exact page keeps one page`() {
        assertEquals(listOf(8), sizes(balancedPages((1..8).toList(), 8)))
    }

    @Test
    fun `nine songs over eight per page balance to five and four`() {
        assertEquals(listOf(5, 4), sizes(balancedPages((1..9).toList(), 8)))
    }

    @Test
    fun `thirteen tiles over six per page spread evenly`() {
        assertEquals(listOf(5, 4, 4), sizes(balancedPages((1..13).toList(), 6)))
    }

    @Test
    fun `every page after balancing has at least two items when the total allows`() {
        for (total in 2..40) {
            val pages = balancedPages((1..total).toList(), 6)
            assertTrue(
                pages.all { it.size >= 2 },
                "total=$total -> ${sizes(pages)} has a lonely page",
            )
            assertEquals((1..total).toList(), pages.flatten())
        }
    }

    @Test
    fun `empty and single item`() {
        assertTrue(balancedPages(emptyList<Int>(), 6).isEmpty())
        assertEquals(listOf(1), sizes(balancedPages(listOf(1), 6)))
    }
}
