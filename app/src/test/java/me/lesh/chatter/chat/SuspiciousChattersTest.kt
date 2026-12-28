package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SuspiciousChattersTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val buffers = MessageBuffers(scope, dispatcher, MutableStateFlow(Settings()))
    private val emotes = object : EmoteSource {
        override fun lookup(channelId: String?, word: String) = null
        override fun lookupOwnTwitch(channelId: String?, word: String) = null
    }
    private val chatters = SuspiciousChatters(buffers, MessageBuilder(emotes, { _, _, _ -> emptyList() }), addWithheld = buffers::add)

    private val monitored = Suspicion(LowTrust.Monitored, BanEvasion.Likely)

    private fun event(id: String, suspicion: Suspicion = monitored) = EventSubEvent.SuspiciousMessage(
        channelId = "1",
        messageId = id,
        userId = "42",
        login = "Viewer",
        displayName = "Viewer",
        text = "hello",
        fragments = emptyList(),
        suspicion = suspicion,
    )

    private fun message(id: String) = ChatItem(id = id, channel = "forsen", kind = MessageKind.Chat, timestamp = 0, login = "viewer", text = "hello")

    private fun chat(body: (shown: () -> List<ChatItem>) -> Unit) = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        body {
            advanceUntilIdle()
            buffers.messages("forsen").value
        }
        watcher.cancel()
    }

    @Test
    fun theMarkGoesOntoAMessageIrcBroughtFirst() = chat { shown ->
        buffers.add(message("a"))
        chatters.onMessage("forsen", event("a"))
        assertEquals(monitored, shown().single().suspicion)
    }

    @Test
    fun aMarkThatCameFirstWaitsForItsMessage() = chat { shown ->
        chatters.onMessage("forsen", event("a"))
        assertEquals(emptyList<ChatItem>(), shown())
        val other = message("b")
        assertSame(other, chatters.marked(other))
        assertEquals(monitored, chatters.marked(message("a")).suspicion)
        // Taken once: the same id is not marked again.
        assertNull(chatters.marked(message("a")).suspicion)
    }

    @Test
    fun aRestrictedChattersMessageIsAddedFromEventSub() = chat { shown ->
        val restricted = Suspicion(LowTrust.Restricted)
        chatters.onMessage("forsen", event("a", restricted))
        val added = shown().single()
        assertEquals("a", added.id)
        assertEquals("Viewer", added.login)
        assertEquals("hello", added.text)
        assertEquals(restricted, added.suspicion)
    }

    @Test
    fun theCardKnowsTheLatestStatus() = chat { _ ->
        chatters.onMessage("forsen", event("a"))
        assertEquals(monitored, chatters.flagged.value["forsen"]?.get("viewer"))
        chatters.onChanged("forsen", "VIEWER", LowTrust.Restricted)
        assertEquals(monitored.copy(status = LowTrust.Restricted, markedByMod = true), chatters.flagged.value["forsen"]?.get("viewer"))
        chatters.onChanged("forsen", "someone", LowTrust.Monitored)
        assertEquals(Suspicion(LowTrust.Monitored, markedByMod = true), chatters.flagged.value["forsen"]?.get("someone"))
        chatters.keepOnly(emptySet())
        assertEquals(emptyMap<String, Map<String, Suspicion>>(), chatters.flagged.value)
    }

    @Test
    fun aModNoMoreSeesNeitherWithheldMessagesNorMarks() = chat { shown ->
        chatters.onMessage("forsen", event("a", Suspicion(LowTrust.Restricted)))
        buffers.add(message("b").copy(suspicion = monitored))
        chatters.keepOnly(emptySet())
        assertEquals(listOf("b" to null), shown().map { it.id to it.suspicion })
    }
}
