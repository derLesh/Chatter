package me.lesh.chatter.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class MenuRowsTest {
    private fun sizes(count: Int, fit: Int) = menuRows((1..count).toList(), fit).map { it.size }

    @Test
    fun whatFitsStaysInOneRow() {
        assertEquals(listOf(5), sizes(5, fit = 5))
        assertEquals(listOf(3), sizes(3, fit = 5))
    }

    @Test
    fun rowsShareTheEntriesWithNoneLeftAlone() {
        assertEquals(listOf(3, 3), sizes(6, fit = 5))
        assertEquals(listOf(3, 3), sizes(6, fit = 4))
        assertEquals(listOf(3, 2, 2), sizes(7, fit = 3))
        assertEquals(listOf(4, 3), sizes(7, fit = 4))
    }

    @Test
    fun theOrderIsKept() {
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5), listOf(6, 7)), menuRows((1..7).toList(), fit = 3))
    }

    @Test
    fun noEntriesAreNoRows() {
        assertEquals(emptyList<List<Int>>(), menuRows(emptyList<Int>(), fit = 4))
    }
}
