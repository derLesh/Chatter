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
import org.junit.Assert.assertTrue
import org.junit.Test

/** A session Twitch has ended while the phone does not know yet, as after a while asleep. */
@OptIn(ExperimentalCoroutinesApi::class)
class EventSubDeadSessionTest {
    private val sockets = FakeWebSockets()

    private class Helix : EventSubApi {
        val ended = mutableSetOf<String>()
        var endedAnswer = SESSION_ENDED
        /** Answers by channel, whatever the session. */
        val answers = mutableMapOf<String, HttpException>()
        /** Channel to session, for every request made. */
        val asked = mutableListOf<Pair<String, String>>()
        val subscribed = mutableListOf<Pair<String, String>>()

        override suspend fun subscribe(type: String, version: String, condition: Map<String, String>, sessionId: String): String {
            val channel = condition.getValue("broadcaster_user_id")
            asked += channel to sessionId
            if (sessionId in ended) throw HttpException(400, endedAnswer)
            answers[channel]?.let { throw it }
            subscribed += channel to sessionId
            return "$channel@$sessionId"
        }

        override suspend fun unsubscribe(subscriptionId: String) = Unit
        override suspend fun findSubscription(type: String, condition: Map<String, String>, sessionId: String) = null
    }

    private val helix = Helix()

    private fun TestScope.client() =
        EventSubClient(sockets, { helix }, backgroundScope, clock = { testScheduler.currentTime + 1_000 })

    private fun TestScope.pass(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    private fun held(channel: String) = EventSubSubscription(
        "channel.chat.user_message_hold",
        "1",
        mapOf("broadcaster_user_id" to channel, "user_id" to "me"),
    )

    private fun welcome(session: String) =
        """{"metadata":{"message_id":"w-$session","message_type":"session_welcome"},
           "payload":{"session":{"id":"$session","keepalive_timeout_seconds":300}}}"""

    /** Lets Twitch keep every connection alive, a new one included, and counts the sockets opened. */
    private fun TestScope.socketsWithin(minutes: Int): Int {
        val before = sockets.opened.size
        repeat(minutes * 6) {
            val socket = sockets.opened.last()
            if (!socket.cancelled) socket.receive(if (it == 0) KEEPALIVE else welcomeOnce(socket))
            pass(10_000)
        }
        return sockets.opened.size - before
    }

    private val welcomed = mutableSetOf<FakeWebSockets.Socket>()
    private fun welcomeOnce(socket: FakeWebSockets.Socket) =
        if (welcomed.add(socket)) welcome("s${sockets.opened.size}") else KEEPALIVE

    @Test
    fun aChannelOpenedOnAnEndedSessionIsSubscribedOnANewOneAtOnce() = runTest {
        val client = client()
        client.update("me", listOf(held("1")))
        sockets.opened.single().receive(welcome("s1"))
        runCurrent()

        helix.ended += "s1"
        client.update("me", listOf(held("2"), held("1")))
        pass(2_000)
        assertEquals(2, sockets.opened.size)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()

        assertEquals(setOf("1" to "s2", "2" to "s2"), helix.subscribed.filter { it.second == "s2" }.toSet())
    }

    /** Twitch closes with 4003 when no request made it within ten seconds, as on a slow network. */
    @Test
    fun requestsThatCameTooLateAreMadeAgainOnTheNextSession() = runTest {
        val client = client()
        client.update("me", listOf(held("1"), held("2")))
        repeat(3) {
            val session = "slow$it"
            helix.ended += session
            val slow = sockets.opened.last()
            slow.receive(welcome(session))
            runCurrent()
            slow.listener.onClosing(slow, 4003, "connection unused")
            pass(10_000)
        }
        sockets.opened.last().receive(welcome("fast"))
        runCurrent()
        assertEquals(setOf("1" to "fast", "2" to "fast"), helix.subscribed.toSet())
    }

    @Test
    fun anUnknownWordingIsAskedAgainOnTheNextSession() = runTest {
        val client = client()
        client.update("me", listOf(held("1")))
        sockets.opened.single().receive(welcome("s1"))
        runCurrent()

        helix.ended += "s1"
        helix.endedAnswer = """{"message":"no such session"}"""
        client.update("me", listOf(held("2"), held("1")))
        // Until the keepalive is overdue.
        pass(317_000)
        assertEquals(2, sockets.opened.size)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()

        assertEquals(setOf("1" to "s2", "2" to "s2"), helix.subscribed.filter { it.second == "s2" }.toSet())
    }

    @Test
    fun aWrongConditionIsAskedForOncePerSession() = runTest {
        helix.answers["bad"] = HttpException(400, """{"message":"invalid condition"}""")
        val client = client()
        client.update("me", listOf(held("bad"), held("1")))
        sockets.opened.single().let {
            welcomed += it
            it.receive(welcome("s1"))
        }
        assertEquals(0, socketsWithin(minutes = 120))
        assertEquals(listOf("bad" to "s1"), helix.asked.filter { it.first == "bad" })
    }

    @Test
    fun onlyAWrongConditionLeavesTheSocketClosed() = runTest {
        helix.answers["bad"] = HttpException(400, """{"message":"invalid condition"}""")
        val client = client()
        client.update("me", listOf(held("bad")))
        val socket = sockets.opened.single()
        socket.receive(welcome("s1"))
        runCurrent()
        socket.listener.onClosing(socket, 4003, "connection unused")
        pass(120 * 60_000L)
        assertEquals(1, sockets.opened.size)
        assertEquals(1, helix.asked.size)
    }

    /** As if Twitch answered this about a session that is fine. */
    @Test
    fun theSameAnswerOnEverySessionDoesNotKeepReconnecting() = runTest {
        helix.answers["odd"] = HttpException(400, SESSION_ENDED)
        val client = client()
        client.update("me", listOf(held("odd"), held("1")))
        sockets.opened.single().let {
            welcomed += it
            it.receive(welcome("s1"))
        }
        runCurrent()
        val opened = socketsWithin(minutes = 120)
        assertTrue("$opened sockets", opened in 1..4)
        val requests = helix.asked.count { it.first == "odd" }
        assertTrue("$requests requests", requests <= 30)
    }

    private companion object {
        const val SESSION_ENDED =
            """{"error":"Bad Request","status":400,"message":"websocket transport session does not exist or has already disconnected"}"""
        const val KEEPALIVE = """{"metadata":{"message_id":"k","message_type":"session_keepalive"},"payload":{}}"""
    }
}
