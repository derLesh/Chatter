package me.lesh.chatter.eventsub

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.chat.ChatWindows
import me.lesh.chatter.chat.Rooms
import me.lesh.chatter.net.EventSubApi
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.testing.FakeWebSockets
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which channel's raids are heard as the user moves between chats. */
@OptIn(ExperimentalCoroutinesApi::class)
class EventSubFeedsTest {
    private val sockets = FakeWebSockets()
    private val rooms = Rooms()
    private val windows = ChatWindows()
    private val page = MutableStateFlow<String?>(null)
    private val chatOpen = MutableStateFlow(true)

    private val requests = mutableListOf<String>()
    private val heard = mutableSetOf<String>()

    private val api = object : EventSubApi {
        override suspend fun subscribe(type: String, version: String, condition: Map<String, String>, sessionId: String): String {
            val id = "$type ${condition.values.first()}"
            requests += "+$id"
            heard += id
            return id
        }

        override suspend fun unsubscribe(subscriptionId: String) {
            requests += "-$subscriptionId"
            heard -= subscriptionId
        }

        override suspend fun findSubscription(type: String, condition: Map<String, String>, sessionId: String) = null
    }

    private fun raidsHeard() = heard.filter { it.startsWith("channel.raid") }

    private fun titlesHeard() = heard.count { it.startsWith("channel.update") }

    /** Logged in with ten joined channels, whose ids are their numbers. */
    private suspend fun TestScope.start() {
        val login = FakeTwitchLogin()
        login.logIn("9")
        for (i in 1..10) rooms.onRoomState("channel$i", mapOf("room-id" to "$i"))
        val client = EventSubClient(sockets, { api }, backgroundScope, clock = { testScheduler.currentTime + 1_000 })
        EventSubFeeds(client, login.auth, rooms, windows, { 0 }, chatOpen, page, backgroundScope).start()
        show("channel1")
        pass(1_500)
        sockets.opened.single().receive(
            """{"metadata":{"message_id":"w","message_type":"session_welcome"},
               "payload":{"session":{"id":"s","keepalive_timeout_seconds":300}}}""",
        )
        pass(SETTLED_MS)
    }

    private fun show(channel: String) {
        page.value = channel
        windows.setChannels(this, setOf(channel))
    }

    private fun TestScope.pass(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun theChannelOnScreenIsHeardOnceTheUserStaysOnIt() = runTest {
        start()
        assertEquals(listOf("channel.raid 1"), raidsHeard())
        requests.clear()

        for (i in 2..5) {
            show("channel$i")
            pass(2_000)
        }
        assertEquals("nothing for the pages passed", emptyList<String>(), requests.filter { "raid" in it })
        pass(SETTLED_MS)
        assertEquals(listOf("-channel.raid 1", "+channel.raid 5"), requests.filter { "raid" in it })
    }

    @Test
    fun aLookNextDoorAndBackAsksForNothing() = runTest {
        start()
        show("channel2")
        pass(SETTLED_MS)
        show("channel1")
        pass(SETTLED_MS)
        requests.clear()

        show("channel2")
        pass(2_000)
        show("channel1")
        pass(SETTLED_MS)
        assertEquals(emptyList<String>(), requests)
    }

    @Test
    fun neverMoreThanHalfOfTwitchsBudgetIsUsed() = runTest {
        start()
        for (i in 2..10) {
            show("channel$i")
            pass(SETTLED_MS)
            assertEquals(1, raidsHeard().size)
            assertEquals(minOf(i, 4), titlesHeard())
        }
    }

    @Test
    fun aCombinedChatHearsNoRaidsAndLeavesTheRoomToTitles() = runTest {
        start()
        for (i in 2..6) {
            show("channel$i")
            pass(SETTLED_MS)
        }
        page.value = "+both"
        pass(SETTLED_MS)
        assertEquals(emptyList<String>(), raidsHeard())
        assertEquals(5, titlesHeard())
    }

    /** The line about the raid is there when the user comes back. */
    @Test
    fun theLastChannelIsStillHeardInTheBackground() = runTest {
        start()
        windows.setChannels(this@EventSubFeedsTest, emptySet())
        pass(SETTLED_MS)
        assertEquals(listOf("channel.raid 1"), raidsHeard())
    }

    private companion object {
        /** Longer than the feeds wait for a page and then for the rest. */
        const val SETTLED_MS = 5_000L
    }
}
