package me.lesh.chatter.emotes

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.FakeWebSockets.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The 7TV connection against a server the tests play themselves. */
@OptIn(ExperimentalCoroutinesApi::class)
class SevenTvEventClientTest {
    private val sockets = FakeWebSockets()
    private val opened get() = sockets.opened

    private fun TestScope.client() = SevenTvEventClient(sockets, backgroundScope, clock = { testScheduler.currentTime + 1_000 })
    private fun TestScope.received(client: SevenTvEventClient): List<SevenTvEvent> {
        val events = mutableListOf<SevenTvEvent>()
        val collector = backgroundScope.launch { client.collectEvents { events += it } }
        runCurrent()
        collector.cancel()
        return events
    }

    private fun Socket.greets(limit: Int = 500) = receive("""{"op":1,"d":{"heartbeat_interval":45000,"subscription_limit":$limit}}""")
    private fun Socket.confirms(times: Int) = repeat(times) { receive("""{"op":5,"d":{"command":"SUBSCRIBE","data":{}}}""") }
    private fun Socket.subscribedTo(id: String) = sent.any { """"op":35""" in it && id in it }
    private val Socket.ended get() = closed || cancelled

    private val emoteSet = SevenTvSubscription.ofObject("emote_set.update", "SET")
    private fun cosmetics(channelId: String) =
        listOf("cosmetic.create", "entitlement.create", "entitlement.delete").map { SevenTvSubscription.ofChannel(it, channelId) }.toSet()

    @Test
    fun badgeAndPaintChangesReachTheChatWithoutLeavingALogEntry() = runTest {
        val client = connectedClient()
        AppLog.clear()

        for (kind in listOf("BADGE", "PAINT")) {
            for (action in listOf("create", "delete")) {
                sockets.opened.single().receive(
                    """
                    {"op":0,"d":{"type":"entitlement.$action","body":{"actor":{"display_name":"TestActor"},
                      "object":{"kind":"$kind","ref_id":"$kind-1","user":{"id":"test-7tv-id","display_name":"TestWearer",
                      "connections":[{"platform":"TWITCH","id":"987654321","username":"test_wearer"}]}}}}}
                    """,
                )
            }
        }
        runCurrent()

        val badge = SevenTvEvent.EntitlementChanged("987654321", "BADGE-1", worn = true, twitchLogin = "test_wearer")
        val paint = badge.copy(refId = "PAINT-1", cosmetic = SevenTvEvent.Cosmetic.Paint)
        assertEquals(listOf(badge, badge.copy(worn = false), paint, paint.copy(worn = false)), received(client))
        assertEquals(emptyList<Pair<String, String>>(), AppLog.entries().map { it.private to it.full })
        client.stop()
    }

    @Test
    fun aMessageThatCannotBeReadEndsNothing() = runTest {
        val client = client()
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        val connection = opened.single().apply { greets() }

        connection.receive("""{"op":"zero"}""")
        connection.receive("""{"op":0,"d":[]}""")
        connection.receive("""{"op":0,"d":{"type":"emote_set.update","body":{"id":"SET","pushed":[null]}}}""")
        connection.receive(renamed("after"))

        assertEquals("after", (received(client).single() as SevenTvEvent.EmoteSetUpdate).renamed.single().second.name)
        assertFalse(connection.ended)
    }

    @Test
    fun noEventIsLostWhileManyArriveAtOnce() = runTest {
        val client = client()
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        val connection = opened.single().apply { greets() }

        repeat(500) { connection.receive(renamed("name$it")) }

        val names = received(client).map { (it as SevenTvEvent.EmoteSetUpdate).renamed.single().second.name }
        assertEquals(List(500) { "name$it" }, names)
    }

    @Test
    fun aConnectionDroppedRightAfterItsHelloIsTriedAgainLessAndLessOften() = runTest {
        val client = client()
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
        val client = client()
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
        left.receive("""{"op":4,"d":{"reason":"RECONNECT"}}""")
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
        val client = client()
        client.setSubscriptions(cosmetics("1") + emoteSet)
        client.start()
        opened.single().greets()

        client.setSubscriptions(cosmetics("1") + SevenTvSubscription.ofObject("emote_set.update", "OTHER"))

        assertFalse(opened.single().ended)
        assertTrue(opened.single().subscribedTo("OTHER"))
        assertTrue(opened.single().sent.any { """"op":36""" in it && "SET" in it })
    }

    @Test
    fun catchUpWaitsForEveryConfirmation() = runTest {
        val client = client()
        client.setSubscriptions(cosmetics("1") + emoteSet)
        client.start()
        opened.last().greets()
        opened.last().confirms(3)
        assertEquals("one is still to come", 0, client.catchUps.value)
        opened.last().confirms(1)
        assertEquals(1, client.catchUps.value)

        client.setSubscriptions(cosmetics("1") + SevenTvSubscription.ofObject("emote_set.update", "OTHER"))
        opened.last().receive("""{"op":5,"d":{"command":"UNSUBSCRIBE","data":{}}}""")
        assertEquals(1, client.catchUps.value)
        opened.last().confirms(1)
        assertEquals("a set added later counts too", 2, client.catchUps.value)

        client.stop()
        client.start()
        opened.last().greets()
        opened.last().confirms(4)
        assertEquals("and so does coming back", 3, client.catchUps.value)
    }

    @Test
    fun aHelloThatMakesNoSenseStillSubscribes() = runTest {
        val client = client()
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        opened.single().receive("""{"op":1,"d":{"heartbeat_interval":[],"subscription_limit":{}}}""")
        assertTrue(opened.single().subscribedTo("SET"))
    }

    @Test
    fun aFullConnectionTakesANewEmoteSetBeforeAChannelsBadges() = runTest {
        val client = client()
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

    @Test
    fun twoMissedHeartbeatsEndTheConnection() = runTest {
        val sockets = FakeWebSockets()
        // A phone started a second ago: its clock is nowhere near the time of day.
        val client = SevenTvEventClient(sockets, backgroundScope, clock = { testScheduler.currentTime + 1_000 })
        client.setSubscriptions(setOf(SevenTvSubscription.ofObject("emote_set.update", "set")))
        client.start()
        val socket = sockets.opened.single()
        socket.receive("""{"op":1,"d":{"heartbeat_interval":25000}}""")
        advanceTimeBy(40_000)
        socket.receive("""{"op":2,"d":{"count":1}}""")

        advanceTimeBy(49_999)
        runCurrent()
        assertFalse(socket.cancelled)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(socket.cancelled)
    }

    private fun TestScope.connectedClient() = client().apply {
        setSubscriptions(setOf(emoteSet))
        start()
        opened.single().apply { greets(); confirms(1) }
    }

    @Test
    fun startWhileConnectedKeepsTheSocketAndTheNextReconnect() = runTest {
        val client = connectedClient()
        client.start()
        assertFalse(opened.single().ended)
        client.setNetwork(null)
        client.setNetwork(WIFI)
        opened.last().apply { greets(); confirms(1) }
        assertEquals(2, opened.size)
        assertEquals(2, client.catchUps.value)
    }

    @Test
    fun startDuringTheWaitBeforeAReconnectKeepsTheWait() = runTest {
        val client = connectedClient()
        opened.single().receive("""{"op":7}""")
        runCurrent()
        client.start()
        assertEquals(1, opened.size)
        advanceTimeBy(2_001)
        assertEquals(2, opened.size)
        opened.last().apply { greets(); confirms(1) }
        assertEquals(2, client.catchUps.value)
    }

    @Test
    fun startAfterStopIsAFreshConnection() = runTest {
        val client = connectedClient()
        client.stop()
        assertTrue(opened.single().closed)
        client.start()
        opened.last().apply { greets(); confirms(1) }
        assertEquals(2, opened.size)
        assertEquals(2, client.catchUps.value)
    }

    @Test
    fun queuedWearersFromDepartedChannelAreDiscarded() = runTest {
        val client = client()
        client.setSubscriptions(cosmetics("1"))
        client.start()
        opened.single().apply { greets(); receive(badge("old")) }
        client.setSubscriptions(cosmetics("2"))
        opened.last().apply { greets(); receive(badge("current")) }
        assertEquals("current", (received(client).single() as SevenTvEvent.EntitlementChanged).twitchUserId)
    }

    @Test
    fun clearingTheCacheDiscardsQueuedAndLateEvents() = runTest {
        val client = client()
        client.setSubscriptions(cosmetics("1"))
        client.start()
        val wearers = mutableListOf("cached")
        backgroundScope.launch {
            client.collectEvents { wearers += (it as SevenTvEvent.EntitlementChanged).twitchUserId }
        }
        runCurrent()
        // The first event has already resumed the collector. The second is still in the queue.
        val old = opened.single().apply {
            greets()
            receive(badge("in flight"))
            receive(badge("queued"))
        }
        client.startOver(wearers::clear)
        old.receive(badge("late"))
        opened.last().apply { greets(); receive(badge("current")) }
        runCurrent()
        assertEquals(listOf("current"), wearers)
    }

    @Test
    fun overflowReconnectsOnceWithBackoffAndCatchesUp() = runTest {
        val client = connectedClient()
        val old = opened.single()
        repeat(2_000) { old.receive(renamed("old")) }
        assertTrue(old.cancelled)
        client.start()
        advanceTimeBy(999)
        assertEquals(1, opened.size)
        advanceTimeBy(1_002)
        assertEquals(2, opened.size)
        opened.last().apply { greets(); confirms(1); receive(renamed("current")) }
        assertEquals(2, client.catchUps.value)
        assertEquals("current", (received(client).single() as SevenTvEvent.EmoteSetUpdate).renamed.single().second.name)
        advanceTimeBy(30_000)
        assertEquals(2, opened.size)
    }

    @Test
    fun replacingTheSocketCancelsItsConfirmationTimeout() = runTest {
        val client = client()
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        val old = opened.single().apply { greets() }
        advanceTimeBy(9_000)
        client.startOver()
        opened.last().greets()
        old.confirms(1)
        advanceTimeBy(1_001)
        assertEquals(0, client.catchUps.value)
        opened.last().confirms(1)
        advanceTimeBy(10_000)
        assertEquals(1, client.catchUps.value)
    }

    @Test
    fun laterReconnectWithoutConfirmationCatchesUpOnceEvenAfterAQuickReturn() = runTest {
        val client = connectedClient()
        advanceTimeBy(12_000)
        assertEquals(1, client.catchUps.value)
        client.setNetwork(null)
        client.setNetwork(WIFI)
        opened.last().greets()
        advanceTimeBy(9_000)
        client.start()
        assertEquals(1, client.catchUps.value)
        advanceTimeBy(1_001)
        assertEquals(2, client.catchUps.value)
        advanceTimeBy(20_000)
        assertEquals(2, client.catchUps.value)
        opened.last().confirms(1)
        assertEquals("cover changes until the late confirmation", 3, client.catchUps.value)
        assertEquals(2, opened.size)
    }

    private fun badge(id: String) =
        """{"op":0,"d":{"type":"entitlement.create","body":{"object":{"kind":"BADGE","ref_id":"badge","user":{"connections":[{"platform":"TWITCH","id":"$id"}]}}}}}"""

    private fun renamed(name: String) =
        """{"op":0,"d":{"type":"emote_set.update","body":{"id":"SET","updated":[{"key":"emotes","old_value":{"id":"E","name":"before"},"value":{"id":"E","name":"$name"}}]}}}"""

    @Test
    fun anotherNetworkReplacesTheSocketThatWentSilent() = runTest {
        val client = client()
        client.setNetwork(WIFI)
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        val onWifi = opened.single().apply { greets(); confirms(1) }
        client.setNetwork(WIFI)
        assertEquals("the same network keeps the socket", 1, opened.size)
        client.setNetwork(MOBILE)
        assertTrue(onWifi.ended)
        assertEquals(2, opened.size)
        opened.last().greets()
        assertTrue(opened.last().subscribedTo("SET"))
        client.stop()
    }

    @Test
    fun aFlappingNetworkOpensOneSocketPerHalfMinute() = runTest {
        val client = client()
        client.setNetwork(WIFI)
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        opened.single().apply { greets(); confirms(1) }
        client.setNetwork(MOBILE)
        opened.last().apply { greets(); confirms(1) }
        repeat(4) {
            client.setNetwork(WIFI)
            client.setNetwork(MOBILE)
        }
        client.setNetwork(WIFI)
        assertEquals(2, opened.size)
        advanceTimeBy(30_001)
        assertEquals(3, opened.size)
        client.stop()
    }

    @Test
    fun aStoppedClientStaysClosedOnAnotherNetwork() = runTest {
        val client = client()
        client.setNetwork(WIFI)
        client.setSubscriptions(setOf(emoteSet))
        client.start()
        opened.single().greets()
        client.stop()
        client.setNetwork(MOBILE)
        advanceTimeBy(60_000)
        assertEquals(1, opened.size)
    }

    private companion object {
        const val WIFI = 100L
        const val MOBILE = 200L
    }
}
