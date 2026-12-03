package me.lesh.chatter.emotes

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The 7TV connection against a server the tests play themselves. */
class SevenTvEventClientTest {
    private class Connection(private val request: Request, val listener: WebSocketListener) : WebSocket {
        val sent = mutableListOf<String>()
        var ended = false

        fun says(text: String) = listener.onMessage(this, text)
        fun greets(limit: Int = 500) = says("""{"op":1,"d":{"heartbeat_interval":45000,"subscription_limit":$limit}}""")
        fun confirms(times: Int) = repeat(times) { says("""{"op":5,"d":{"command":"SUBSCRIBE","data":{}}}""") }
        fun subscribedTo(id: String) = sent.any { """"op":35""" in it && id in it }

        override fun request() = request
        override fun queueSize() = 0L
        override fun send(text: String) = sent.add(text)
        override fun send(bytes: ByteString) = true
        override fun close(code: Int, reason: String?) = true.also { ended = true }
        override fun cancel() {
            ended = true
        }
    }

    private val opened = mutableListOf<Connection>()
    private val sockets = WebSocket.Factory { request, listener -> Connection(request, listener).also { opened += it } }

    private val emoteSet = SevenTvSubscription.ofObject("emote_set.update", "SET")
    private fun cosmetics(channelId: String) =
        listOf("cosmetic.create", "entitlement.create", "entitlement.delete").map { SevenTvSubscription.ofChannel(it, channelId) }.toSet()

    @Test
    fun aMessageThatCannotBeReadEndsNothing() = runTest {
        val client = SevenTvEventClient(sockets, backgroundScope)
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        val connection = opened.single().apply { greets() }

        connection.says("""{"op":"zero"}""")
        connection.says("""{"op":0,"d":[]}""")
        connection.says("""{"op":0,"d":{"type":"emote_set.update","body":{"id":"SET","pushed":[null]}}}""")
        connection.says(renamed("after"))

        assertEquals("after", (client.events.first() as SevenTvEvent.EmoteSetUpdate).renamed.single().second.name)
        assertFalse(connection.ended)
    }

    @Test
    fun noEventIsLostWhileManyArriveAtOnce() = runTest {
        val client = SevenTvEventClient(sockets, backgroundScope)
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        val connection = opened.single().apply { greets() }

        repeat(500) { connection.says(renamed("name$it")) }

        val names = client.events.take(500).toList().map { (it as SevenTvEvent.EmoteSetUpdate).renamed.single().second.name }
        assertEquals(List(500) { "name$it" }, names)
    }

    @Test
    fun aConnectionDroppedRightAfterItsHelloIsTriedAgainLessAndLessOften() = runTest {
        val client = SevenTvEventClient(sockets, backgroundScope)
        client.setSubscriptions(setOf(emoteSet))
        client.start()

        fun drop() = opened.last().let {
            it.greets()
            it.listener.onClosing(it, 4005, "")
        }
        drop()
        advanceTimeBy(2_001)
        assertEquals("after one to two seconds", 2, opened.size)
        drop()
        advanceTimeBy(1_999)
        assertEquals("after two to three", 2, opened.size)
        advanceTimeBy(1_002)
        assertEquals(3, opened.size)
        drop()
        advanceTimeBy(3_999)
        assertEquals("after four to five", 3, opened.size)
    }

    /** 7TV goes on sending a channel's badges and paints after an unsubscribe. */
    @Test
    fun leavingAChannelsBadgesTakesANewConnection() = runTest {
        val client = SevenTvEventClient(sockets, backgroundScope)
        client.setSubscriptions(cosmetics("1") + cosmetics("2") + emoteSet)
        client.start()
        opened.single().greets()

        client.setSubscriptions(cosmetics("1") + emoteSet)
        runCurrent()

        val left = opened.first()
        assertTrue(left.ended)
        assertEquals(2, opened.size)
        // What the old one still says is not about the new one.
        left.listener.onClosing(left, 1000, "")
        left.listener.onFailure(left, IOException("Canceled"), null)
        left.says("""{"op":4,"d":{"reason":"RECONNECT"}}""")
        advanceTimeBy(3_000)
        assertFalse(opened.last().ended)
        assertEquals(2, opened.size)
        opened.last().greets()
        assertTrue(opened.last().subscribedTo("SET"))
        assertTrue(opened.last().subscribedTo("\"1\""))
        assertFalse(opened.last().subscribedTo("\"2\""))
    }

    @Test
    fun anotherEmoteSetKeepsTheConnection() = runTest {
        val client = SevenTvEventClient(sockets, backgroundScope)
        client.setSubscriptions(cosmetics("1") + emoteSet)
        client.start()
        opened.single().greets()

        client.setSubscriptions(cosmetics("1") + SevenTvSubscription.ofObject("emote_set.update", "OTHER"))

        assertFalse(opened.single().ended)
        assertTrue(opened.single().subscribedTo("OTHER"))
        assertTrue(opened.single().sent.any { """"op":36""" in it && "SET" in it })
    }

    @Test
    fun subscribedIsOnlyWhat7tvConfirmed() = runTest {
        val client = SevenTvEventClient(sockets, backgroundScope)
        client.setSubscriptions(cosmetics("1") + emoteSet)
        client.start()
        opened.last().greets()
        opened.last().confirms(3)
        assertEquals("one is still to come", 0, client.timesSubscribed.value)
        opened.last().confirms(1)
        assertEquals(1, client.timesSubscribed.value)

        client.setSubscriptions(cosmetics("1") + SevenTvSubscription.ofObject("emote_set.update", "OTHER"))
        opened.last().says("""{"op":5,"d":{"command":"UNSUBSCRIBE","data":{}}}""")
        assertEquals(1, client.timesSubscribed.value)
        opened.last().confirms(1)
        assertEquals("a set added later counts too", 2, client.timesSubscribed.value)

        client.stop()
        client.start()
        opened.last().greets()
        opened.last().confirms(4)
        assertEquals("and so does coming back", 3, client.timesSubscribed.value)
    }

    @Test
    fun aHelloThatMakesNoSenseStillSubscribes() = runTest {
        val client = SevenTvEventClient(sockets, backgroundScope)
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        opened.single().says("""{"op":1,"d":{"heartbeat_interval":[],"subscription_limit":{}}}""")
        assertTrue(opened.single().subscribedTo("SET"))
    }

    @Test
    fun aFullConnectionTakesANewEmoteSetBeforeAChannelsBadges() = runTest {
        val client = SevenTvEventClient(sockets, backgroundScope)
        client.setSubscriptions(cosmetics("1") + emoteSet)
        client.start()
        opened.single().greets(limit = 5)
        assertTrue(opened.single().subscribedTo("\"1\""))

        client.setSubscriptions(cosmetics("1") + emoteSet + SevenTvSubscription.ofObject("emote_set.update", "OTHER"))
        opened.last().greets(limit = 5)

        assertEquals(2, opened.last().sent.size)
        assertTrue(opened.last().subscribedTo("OTHER"))
    }

    @Test
    fun subscriptionsStayWithin7tvsLimitWithEmotesFirst() {
        val all = cosmetics("1") + cosmetics("2") + emoteSet
        assertEquals(all, SevenTvEventClient.fitting(all, 500))
        assertEquals("four a channel, with the one 7TV adds", all, SevenTvEventClient.fitting(all, 9))
        assertEquals(cosmetics("1") + emoteSet, SevenTvEventClient.fitting(all, 8))
        assertEquals(setOf(emoteSet), SevenTvEventClient.fitting(all, 4))
    }

    private fun renamed(name: String) =
        """{"op":0,"d":{"type":"emote_set.update","body":{"id":"SET","updated":[{"key":"emotes","old_value":{"id":"E","name":"before"},"value":{"id":"E","name":"$name"}}]}}}"""
}
