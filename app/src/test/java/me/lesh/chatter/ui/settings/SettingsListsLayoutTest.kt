package me.lesh.chatter.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which corners the tiles of a group get, and what the long lists tell their rows apart by. */
class SettingsListsLayoutTest {
    @Test
    fun stayingTilesCountOnlyEachOther() {
        assertEquals(listOf(TilePlace(0, 3), TilePlace(1, 3), TilePlace(2, 3)), tilePlaces(listOf(true, true, true)))
        // The last one leaves: the one above it is the last already.
        assertEquals(listOf(TilePlace(0, 2), TilePlace(1, 2), TilePlace(2, 3)), tilePlaces(listOf(true, true, false)))
        assertEquals(listOf(TilePlace(0, 3), TilePlace(0, 2), TilePlace(1, 2)), tilePlaces(listOf(false, true, true)))
        assertEquals(listOf(TilePlace(0, 1)), tilePlaces(listOf(false)))
        assertEquals(emptyList<TilePlace>(), tilePlaces(emptyList()))
    }

    @Test
    fun aRepeatedKeyGetsANumber() {
        val places = listOf("a", "b", "a", "a#2", "a").withUniqueKeys { it }
        assertEquals(listOf("a", "b", "a#2", "a#2#2", "a#3"), places.map { it.key })
        assertEquals(listOf("a", "b", "a", "a#2", "a"), places.map { it.item })
        assertEquals(listOf(0, 1, 2, 3, 4), places.map { it.index })
    }

    @Test
    fun aRowKeepsItsKeyWhenAnotherGoes() {
        val before = listOf("a", "b", "c").withUniqueKeys { it }.associate { it.item to it.key }
        val after = listOf("a", "c").withUniqueKeys { it }.associate { it.item to it.key }
        assertEquals(before - "b", after)
    }

    @Test
    fun groupsWithoutATitleOrWithTheSameOneAreToldApart() {
        val keys = UniqueKeys()
        assertEquals(listOf("null", "7", "null#2", "7#2"), listOf(null, 7, null, 7).map { keys.of("$it") })
    }
}
