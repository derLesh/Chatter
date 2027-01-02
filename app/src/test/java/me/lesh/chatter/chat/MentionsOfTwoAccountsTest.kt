package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Test

/** One inbox file holds the mentions of every account on the phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class MentionsOfTwoAccountsTest {
    private fun mention(id: String, at: Long) =
        ChatItem(id = id, channel = "forsen", kind = MessageKind.Chat, timestamp = at, login = "a", text = "@name")

    @Test
    fun aBusyAccountLeavesTheOthersMentionsAlone() = runTest {
        val active = MutableStateFlow<String?>("quiet")
        val inbox = MentionInboxRepository(MemoryStore(), active, backgroundScope)
        repeat(3) { inbox.add(mention("quiet-$it", at = it.toLong()), read = false, account = "quiet") }

        active.value = "busy"
        repeat(300) { inbox.add(mention("busy-$it", at = 1_000L + it), read = false, account = "busy") }
        active.value = "quiet"
        runCurrent()

        assertEquals("unread mentions of the quiet account", 3, inbox.unreadCount.value)
    }

    @Test
    fun eachAccountKeepsItsNewestMentions() = runTest {
        val active = MutableStateFlow<String?>("busy")
        val inbox = MentionInboxRepository(MemoryStore(), active, backgroundScope)
        inbox.add(mention("quiet", at = 0), read = false, account = "quiet")
        repeat(310) { inbox.add(mention("busy-$it", at = 1_000L + it), read = false, account = "busy") }
        inbox.add(mention("late", at = 1), read = false, account = "busy")
        runCurrent()

        assertEquals((309 downTo 10).map { "busy-$it" }, inbox.mentions.value.map { it.id })
    }
}
