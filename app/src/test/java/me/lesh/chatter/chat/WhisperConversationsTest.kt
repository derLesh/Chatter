package me.lesh.chatter.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.coroutines.EmptyCoroutineContext

/** Received and sent whispers become one conversation per person, like a chat app shows them. */
@OptIn(ExperimentalCoroutinesApi::class)
class WhisperConversationsTest {
    @get:Rule
    val disk = TemporaryFolder()

    private fun inbox(scope: CoroutineScope) = WhisperInboxRepository(
        WhisperFiles(disk.root, UnsavedChanges()),
        MemoryStore(),
        MutableStateFlow("me"),
        MutableStateFlow(listOf("me")),
        scope,
        io = EmptyCoroutineContext,
    )

    private fun received(
        id: String,
        login: String,
        name: String = login,
        read: Boolean = false,
        color: Int? = null,
        userId: String? = "id-$login",
    ) = InboxWhisper(id = id, login = login, userId = userId, displayName = name, text = "hi", timestamp = 0, color = color, read = read)

    private fun sent(id: String, login: String, userId: String? = null) =
        InboxWhisper(id = id, login = login, userId = userId, displayName = login, text = "hey", timestamp = 0, read = true, outgoing = true)

    @Test
    fun groupsByPersonWithTheMostRecentFirst() {
        val conversations = conversationsOf(listOf(received("3", "mila"), sent("2", "bob"), received("1", "mila")))
        assertEquals(listOf("mila", "bob"), conversations.map { it.login })
        assertEquals("3", conversations[0].latest.id)
    }

    @Test
    fun takesTheNameAndColorFromTheirOwnWhispers() {
        val conversation = conversationsOf(listOf(sent("2", "mila"), received("1", "Mila", name = "Mila", color = 7))).single()
        assertEquals("mila", conversation.login)
        assertEquals("Mila", conversation.displayName)
        assertEquals(7, conversation.color)
        assertEquals("id-Mila", conversation.userId)
    }

    @Test
    fun aLoginTakenOverBySomeoneElseDoesNotFindTheirPredecessor() {
        val conversations = conversationsOf(listOf(received("1", "mila", userId = "7")))
        assertEquals("1", conversations.conversationWith("mila", userId = null)?.latest?.id)
        assertEquals("1", conversations.conversationWith("mila_new", userId = "7")?.latest?.id)
        assertEquals(null, conversations.conversationWith("mila", userId = "8"))
        val withoutId = conversationsOf(listOf(sent("2", "mila")))
        assertEquals("2", withoutId.conversationWith("mila", userId = "7")?.latest?.id)
    }

    @Test
    fun countsOnlyTheirUnreadWhispers() {
        val conversation = conversationsOf(listOf(sent("3", "mila"), received("2", "mila"), received("1", "mila", read = true))).single()
        assertEquals(1, conversation.unread)
    }

    @Test
    fun keepsOneConversationWhenTheyChangeTheirName() {
        val conversations = conversationsOf(
            listOf(
                received("4", "mila_new", name = "Mila_New", userId = "7"),
                sent("3", "mila_old"),
                received("2", "mila_old", name = "Mila_Old", userId = "7", color = 5),
                received("1", "mila_old", name = "Mila_Old", userId = null),
            ),
        )
        val conversation = conversations.single()
        assertEquals("mila_new", conversation.login)
        assertEquals("Mila_New", conversation.displayName)
        assertEquals("7", conversation.userId)
        assertEquals(5, conversation.color)
        assertEquals(listOf("4", "3", "2", "1"), conversation.whispers.map { it.id })
        assertEquals(3, conversation.unread)
    }

    @Test
    fun aLoginTakenOverBySomeoneElseStartsTheirOwnConversation() {
        val conversations = conversationsOf(
            listOf(
                received("3", "mila", userId = "8"),
                sent("2", "mila"),
                received("1", "mila", userId = "7"),
            ),
        )
        assertEquals(listOf(listOf("3", "2"), listOf("1")), conversations.map { c -> c.whispers.map { it.id } })
        assertEquals(2, conversations.map { it.key }.distinct().size)
    }

    @Test
    fun anAllDigitLoginIsNotTakenForAUserId() {
        val conversations = conversationsOf(listOf(sent("2", "7"), received("1", "mila", userId = "7")))
        assertEquals(listOf("7", "mila"), conversations.map { it.login })
    }

    @Test
    fun anOldLoginStillFindsTheConversation() {
        val conversations = conversationsOf(
            listOf(received("3", "bob"), received("2", "mila_new", userId = "7"), received("1", "mila_old", userId = "7")),
        )
        assertEquals("mila_new", conversations.conversationWith("Mila_Old", userId = null)?.login)
        assertEquals("mila_new", conversations.conversationWith("someone", userId = "7")?.login)
        assertEquals(null, conversations.conversationWith("someone", userId = null))
    }

    @Test
    fun aSentWhisperIsKeptForTheAccountThatSentIt() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(received("1", "mila", name = "Mila").copy(owner = "me"))
        inbox.addSent(SentWhisper("sent-1", owner = "me", login = "mila", userId = "id-mila", displayName = null, text = "on my way", timestamp = 5))
        runCurrent()

        val reply = inbox.whispers.value.first()
        assertTrue(reply.outgoing)
        assertTrue(reply.read)
        assertEquals("Mila", reply.displayName)
        assertEquals(listOf("on my way", "hi"), inbox.conversations.value.single().whispers.map { it.text })
    }

    @Test
    fun aSentWhisperForAnAccountNoLongerOnThePhoneIsDropped() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.addSent(SentWhisper("sent-1", owner = "gone", login = "mila", userId = "id-mila", displayName = "Mila", text = "hi", timestamp = 5))
        runCurrent()
        assertEquals(emptyList<InboxWhisper>(), inbox.whispers.value)
    }

    @Test
    fun readingAndDeletingAConversationLeavesTheOthers() = runTest {
        val inbox = inbox(backgroundScope)
        inbox.add(received("2", "bob").copy(owner = "me"))
        inbox.add(received("1", "mila").copy(owner = "me"))
        runCurrent()

        inbox.markConversationRead(inbox.conversations.value.conversationWith("MILA", userId = null)!!)
        runCurrent()
        assertEquals(mapOf("mila" to 0, "bob" to 1), inbox.conversations.value.associate { it.login to it.unread })

        inbox.clearConversation(inbox.conversations.value.conversationWith("bob", userId = null)!!)
        runCurrent()
        assertEquals(listOf("mila"), inbox.conversations.value.map { it.login })
    }
}
