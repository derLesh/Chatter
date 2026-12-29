package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MissedMentionsTest {
    private val scope = TestScope()
    private val account = MutableStateFlow<String?>("1")
    private val missed = MissedMentions(account, scope.backgroundScope)
    private val inbox = MentionInboxRepository(MemoryStore(), account, scope.backgroundScope)

    private fun message(id: String, channel: String = "forsen", at: Long = 0, sharedId: String? = null, partner: String? = null) =
        ChatItem(
            id = id, channel = channel, kind = MessageKind.Chat, timestamp = at, login = "someone", text = "@lukas",
            isMention = true, sharedId = sharedId, sourceRoomId = partner,
        )

    /** The missed ones in a chat that has [loaded], in the order the button goes through them. */
    private fun jumps(vararg loaded: ChatItem): List<String> {
        scope.runCurrent()
        return loaded.toList().missedMentions(missed.keys.value).map { it.id }
    }

    private suspend fun open(channel: String) = missed.add(inbox.markChannelRead(channel).map { it.mentionKey }, "1")

    @Test
    fun whatWasUnreadWhenItsChatWasOpenedIsMissed() = scope.runTest {
        inbox.add(message("read"), read = true, account = "1")
        inbox.add(message("unread"), read = false, account = "1")
        inbox.add(message("elsewhere", channel = "xqc"), read = false, account = "1")
        open("forsen")
        assertEquals(listOf("unread"), jumps(message("read"), message("unread"), message("elsewhere", channel = "xqc")))
    }

    @Test
    fun openingAChatAgainAddsNothingSeenSince() = scope.runTest {
        inbox.add(message("a"), read = false, account = "1")
        open("forsen")
        missed.onSeen(setOf("a"))
        open("forsen")
        assertEquals(emptyList<String>(), jumps(message("a")))
    }

    @Test
    fun theOldestInTheChatComesFirstWhateverArrivedFirst() = scope.runTest {
        missed.add(listOf("c"), "1")
        missed.add(listOf("a", "b"), "1")
        val loaded = arrayOf(message("a", at = 1), message("b", at = 2), message("other", at = 3), message("c", at = 4))
        assertEquals(listOf("a", "b", "c"), jumps(*loaded))
        missed.onSeen(setOf("a"))
        assertEquals(listOf("b", "c"), jumps(*loaded))
    }

    @Test
    fun oneScrolledPastIsSeen() = scope.runTest {
        missed.add(listOf("a", "b", "c"), "1")
        missed.onSeen(setOf("b", "not a missed one"))
        assertEquals(listOf("a", "c"), jumps(message("a"), message("b"), message("c")))
    }

    @Test
    fun oneDrawnBeforeItsArrivalGotHereIsNotMissed() = scope.runTest {
        missed.onSeen(setOf("a"))
        missed.add(listOf("a"), "1")
        assertEquals(emptyList<String>(), jumps(message("a")))
    }

    @Test
    fun oneTrimmedAwayNoLongerCounts() = scope.runTest {
        missed.add(listOf("old", "new"), "1")
        assertEquals(listOf("old", "new"), jumps(message("old"), message("new")))
        assertEquals(listOf("new"), jumps(message("new"), message("later")))
    }

    @Test
    fun aCombinedChatCountsThoseOfAllItsChannels() = scope.runTest {
        inbox.add(message("f"), read = false, account = "1")
        inbox.add(message("x", channel = "xqc"), read = false, account = "1")
        open("forsen")
        open("xqc")
        val combined = newestMerged(
            listOf(listOf(message("f", at = 20)), listOf(message("x", channel = "xqc", at = 10))),
            showingDeleted = emptyList(),
            limit = 50,
        )
        assertEquals(listOf("x", "f"), jumps(*combined.toTypedArray()))
    }

    /** The inbox has the copy that came first, and a combined chat shows the one from where it was written. */
    @Test
    fun aSharedChatMessageIsTheSameMentionInEachOfItsChannels() = scope.runTest {
        val copy = message("copy", sharedId = "original", partner = "2")
        val original = message("original", channel = "xqc", sharedId = "original")
        inbox.add(copy, read = false, account = "1")
        open("forsen")
        val combined = newestMerged(listOf(listOf(copy), listOf(original)), showingDeleted = emptyList(), limit = 50)
        assertEquals(listOf("original"), jumps(*combined.toTypedArray()))
        missed.onSeen(setOf("original"))
        assertEquals(emptyList<String>(), jumps(copy))
    }

    @Test
    fun anotherAccountsMentionsAreNotThisOnes() = scope.runTest {
        missed.add(listOf("a"), "1")
        account.value = "2"
        assertEquals(emptyList<String>(), jumps(message("a")))
        account.value = "1"
        assertEquals(listOf("a"), jumps(message("a")))
    }
}
