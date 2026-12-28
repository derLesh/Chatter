package me.lesh.chatter.chat

import kotlinx.coroutines.test.runTest
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Test

class DeliveredSendsTest {
    @Test
    fun onlyTheLastTwentyAreKept() = runTest {
        val sends = DeliveredSends(MemoryStore())
        assertEquals(emptySet<String>(), sends.all())
        repeat(25) { sends.add("id$it") }
        assertEquals((5..24).map { "id$it" }.toSet(), sends.all())
    }
}
