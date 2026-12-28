package me.lesh.chatter.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a message of the user's own takes a list to its newest one. */
class FollowNewestTest {
    /** Whether [newestFirst] starts with a new message whose key says it is the user's. */
    private fun startsWithNewOwn(newestFirst: List<String>, known: Set<String>) =
        newestFirst.startsWithNewOwn(known, key = { it }, isOwn = { it.startsWith("own") })

    @Test
    fun anOwnMessageCountsOnceEvenWithOthersAfterIt() {
        val messages = listOf("b", "own", "a")
        assertTrue(startsWithNewOwn(messages, known = setOf("a")))
        assertFalse(startsWithNewOwn(messages, known = messages.toSet()))
    }

    @Test
    fun messagesOfOthersDoNotCount() = assertFalse(startsWithNewOwn(listOf("c", "b", "a"), known = setOf("a")))

    @Test
    fun anOwnMessageThatIsTheNewestAgainDoesNotCount() =
        assertFalse(startsWithNewOwn(listOf("own", "a"), known = setOf("a", "own", "deleted")))

    @Test
    fun anOlderOwnMessageFromALateHistoryDoesNotCount() =
        assertFalse(startsWithNewOwn(listOf("a", "own"), known = setOf("a")))
}
