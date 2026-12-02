package me.lesh.chatter.badges

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentDefinitionsTest {
    @Test
    fun wornDefinitionsStayWhileUnreferencedDefinitionsMakeRoom() {
        val wearers = RecentWearers(max = 2)
        val definitions = RecentDefinitions<String>(max = 3, referenced = wearers::cosmeticIds)
        definitions["a"] = "worn a"
        definitions["b"] = "worn b"
        wearers.put(WornCosmetic("1", "a", toldAt = 0L))
        wearers.put(WornCosmetic("2", "b", toldAt = 0L))
        repeat(100) { definitions["pending-$it"] = "$it" }
        assertEquals(3, definitions.values.size)
        assertEquals("worn a", definitions["a"])
        assertEquals("worn b", definitions["b"])
        assertEquals("99", definitions["pending-99"])
        assertNull(definitions["pending-98"])
    }

    @Test
    fun aDefinitionCanArriveBeforeItsWearer() {
        val wearers = RecentWearers(max = 2)
        val definitions = RecentDefinitions<String>(max = 3, referenced = wearers::cosmeticIds)
        definitions["a"] = "badge"
        wearers.put(WornCosmetic("1", "a", toldAt = 0L))
        assertEquals("badge", definitions[wearers["1"]!!.cosmeticId])
        wearers.remove("1", "a")
        repeat(3) { definitions["b$it"] = "$it" }
        assertNull(definitions["a"])
    }

    @Test
    fun wearerEvictionLetsOldDefinitionsMakeRoomToo() {
        val wearers = RecentWearers(max = 1)
        val definitions = RecentDefinitions<String>(max = 2, referenced = wearers::cosmeticIds)
        definitions["a"] = "old"
        wearers.put(WornCosmetic("1", "a", toldAt = 0L))
        definitions["b"] = "current"
        wearers.put(WornCosmetic("2", "b", toldAt = 0L))
        definitions["c"] = "pending"
        assertNull(definitions["a"])
        assertEquals(listOf("current", "pending"), definitions.values)
    }
}
