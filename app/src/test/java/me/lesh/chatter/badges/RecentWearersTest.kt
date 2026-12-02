package me.lesh.chatter.badges

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentWearersTest {
    private fun RecentWearers.wear(userId: String, cosmeticId: String, toldAt: Long = 0L) = put(WornCosmetic(userId, cosmeticId, toldAt))

    @Test
    fun theUserSeenLongestAgoMakesRoomForANewOne() {
        val wearers = RecentWearers(max = 2)
        wearers.wear("1", "a")
        wearers.wear("2", "b")
        wearers.wear("3", "c")
        assertNull(wearers["1"])
        assertEquals("b", wearers["2"]?.cosmeticId)
        assertEquals("c", wearers["3"]?.cosmeticId)
        assertEquals(2, wearers.size)
    }

    @Test
    fun aUserWhoKeepsChattingStaysIn() {
        val wearers = RecentWearers(max = 2)
        wearers.wear("1", "a")
        wearers.wear("2", "b")
        wearers["1"]
        wearers.wear("3", "c")
        assertEquals("a", wearers["1"]?.cosmeticId)
        assertNull(wearers["2"])
    }

    @Test
    fun takingOffAnOldCosmeticKeepsTheNewOne() {
        val wearers = RecentWearers(max = 10)
        wearers.wear("1", "new")
        wearers.remove("1", "old")
        assertEquals("new", wearers["1"]?.cosmeticId)
        wearers.remove("1", "new")
        assertNull(wearers["1"])
    }

    @Test
    fun theLatestAreThoseSeenLastWithoutTheOldOnes() {
        val wearers = RecentWearers(max = 10)
        wearers.wear("old", "a", toldAt = 100)
        wearers.wear("1", "a", toldAt = 200)
        wearers.wear("2", "b", toldAt = 200)
        wearers.wear("3", "c", toldAt = 200)
        wearers["1"]
        wearers["old"]
        assertTrue(wearers.dropToldUntil(100))
        assertFalse(wearers.dropToldUntil(100))
        assertEquals(listOf("3", "1"), wearers.latest(count = 2).map { it.userId })
    }
}
