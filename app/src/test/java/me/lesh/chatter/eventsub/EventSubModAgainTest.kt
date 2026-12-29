package me.lesh.chatter.eventsub

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.EventSubApi
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.testing.FakeWebSockets
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A mod who is timed out loses the role and gets it back a moment later, often from a bot. Twitch
 * ends the subscriptions with `moderator_removed`
 * (https://dev.twitch.tv/docs/eventsub/manage-subscriptions/), and IRC says nothing about the role
 * until the user writes, so what is wanted stays the same all along.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EventSubModAgainTest {
    private val sockets = FakeWebSockets()

    private class Helix : EventSubApi {
        var moderates = true
        val subscribed = mutableListOf<String>()
        var asked = 0

        override suspend fun subscribe(type: String, version: String, condition: Map<String, String>, sessionId: String): String {
            asked++
            if (!moderates && type != "user.whisper.message") throw HttpException(403, """{"message":"subscription missing proper authorization"}""")
            subscribed += sessionId
            return "$type@$sessionId"
        }

        override suspend fun unsubscribe(subscriptionId: String) = Unit
        override suspend fun findSubscription(type: String, condition: Map<String, String>, sessionId: String) = null
    }

    private val helix = Helix()

    private val held =
        EventSubSubscription("automod.message.hold", "2", mapOf("broadcaster_user_id" to "1", "moderator_user_id" to "me"))
    private val wanted = listOf(held, EventSubSubscription("user.whisper.message", "1", mapOf("user_id" to "me")))

    private fun TestScope.started(wanted: List<EventSubSubscription> = this@EventSubModAgainTest.wanted) =
        EventSubClient(sockets, { helix }, backgroundScope, clock = { testScheduler.currentTime + 1_000 }).also {
            it.setNetwork(1)
            it.update("me", wanted)
        }

    private fun TestScope.pass(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    private fun TestScope.welcome(session: String) {
        sockets.opened.last().receive(
            """{"metadata":{"message_id":"w-$session","message_type":"session_welcome"},
               "payload":{"session":{"id":"$session","keepalive_timeout_seconds":300}}}""",
        )
        runCurrent()
    }

    private fun TestScope.roleRemoved(session: String) {
        sockets.opened.last().receive(
            """{"metadata":{"message_id":"r${testScheduler.currentTime}","message_type":"revocation","subscription_type":"automod.message.hold"},
               "payload":{"subscription":{"id":"automod.message.hold@$session","status":"moderator_removed","type":"automod.message.hold"}}}""",
        )
        runCurrent()
    }

    @Test
    fun aModAgainHearsOfHeldMessagesAgainOnTheNextSession() = runTest {
        val client = started()
        welcome("s1")
        roleRemoved("s1")
        pass(60 * 60_000L)

        // Hours later: Wi-Fi is gone for a moment, and with it the session.
        client.setNetwork(null)
        pass(10_000)
        client.setNetwork(2)
        client.update("me", wanted)
        welcome("s2")
        pass(60 * 60_000L)
        assertEquals(listOf("s2", "s2"), helix.subscribed.filter { it == "s2" })
    }

    /** The same, but the session was new while the user was no mod. */
    @Test
    fun aModAgainHearsOfHeldMessagesAgainAfterARefusal() = runTest {
        val client = started()
        helix.moderates = false
        welcome("s1")
        pass(10 * 60_000L)
        helix.moderates = true
        client.setNetwork(null)
        pass(10_000)
        client.setNetwork(2)
        client.update("me", wanted)
        welcome("s2")
        pass(60 * 60_000L)
        assertEquals(listOf("s2", "s2"), helix.subscribed.filter { it == "s2" })
    }

    @Test
    fun aSentMessageThatShowsTheModBadgeBringsHeldMessagesBackAtOnce() = runTest {
        val client = started(listOf(held))
        welcome("s1")
        // Twice within a few minutes, and the second time is noticed just as fast.
        repeat(2) {
            roleRemoved("s1")
            pass(60_000)
            client.modSeen("1")
            runCurrent()
        }
        assertEquals(listOf("s1", "s1", "s1"), helix.subscribed)
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun theBadgeOfAnotherChannelAsksForNothing() = runTest {
        val client = started()
        helix.moderates = false
        welcome("s1")
        client.modSeen("2")
        runCurrent()
        assertEquals(wanted.size, helix.asked)
    }

    /** Twitch closes a socket on which it refused everything. */
    @Test
    fun theModBadgeOpensTheSocketTwitchClosedAsUnused() = runTest {
        val client = started(listOf(held))
        helix.moderates = false
        welcome("s1")
        val unused = sockets.opened.single()
        unused.listener.onClosing(unused, 4003, "connection unused")
        pass(60 * 60_000L)
        assertEquals(1, sockets.opened.size)

        helix.moderates = true
        client.modSeen("1")
        welcome("s2")
        assertEquals(listOf("s2"), helix.subscribed)
    }

    /** Refused for good, with the badge in the answer to a message every minute. */
    @Test
    fun aLastingRefusalIsAskedAboutTwiceAnHourAtMost() = runTest {
        val client = started(listOf(held))
        helix.moderates = false
        welcome("s1")
        repeat(120) {
            val socket = sockets.opened.last()
            if (!socket.cancelled && !socket.closed) {
                socket.receive("""{"metadata":{"message_id":"k$it","message_type":"session_keepalive"},"payload":{}}""")
            }
            client.modSeen("1")
            pass(60_000)
        }
        assertEquals(1 + 4, helix.asked)
        assertEquals(1, sockets.opened.size)
    }
}
