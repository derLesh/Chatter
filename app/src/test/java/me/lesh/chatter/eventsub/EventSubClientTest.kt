package me.lesh.chatter.eventsub

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.EventSubApi
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.pass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventSubClientTest {
    private val sockets = FakeWebSockets()

    /** Plays Helix: remembers who subscribed what, and refuses what [refuse] names. */
    private class FakeApi : EventSubApi {
        val subscribed = mutableListOf<Pair<String, String>>()
        val attempts = mutableListOf<String>()
        val refuse = mutableSetOf<String>()
        /** Types that would go over Twitch's budget. */
        val noRoomFor = mutableSetOf<String>()
        /** What every request is answered with while set. */
        var answer: HttpException? = null
        /** Sessions whose requests never get an answer, like on a network that just died. */
        val stalled = mutableSetOf<String>()
        /** Called before a request gets its answer. */
        var whileAsking: () -> Unit = {}

        override suspend fun subscribe(type: String, version: String, condition: Map<String, String>, sessionId: String): String {
            attempts += type
            if (sessionId in stalled) awaitCancellation()
            val answer = answer
            whileAsking()
            answer?.let { throw it }
            if (type in refuse) throw HttpException(403, "")
            if (type in noRoomFor) throw HttpException(429, "")
            subscribed += type to sessionId
            return "$type@$sessionId"
        }

        /** How long Twitch takes to end a subscription. */
        var endingTakesMs = 0L

        override suspend fun unsubscribe(subscriptionId: String) {
            delay(endingTakesMs)
            ended += subscriptionId
        }

        val ended = mutableListOf<String>()

        override suspend fun findSubscription(type: String, condition: Map<String, String>, sessionId: String) = null
    }

    private val apis = HashMap<String, FakeApi>()

    /** How long the phone slept. The clock counts it, waits do not. */
    private var asleep = 0L

    private fun TestScope.client() = EventSubClient(
        sockets,
        { owner -> apis.getOrPut(owner, ::FakeApi) },
        backgroundScope,
        // A phone started a second ago: its clock is nowhere near the time of day.
        clock = { testScheduler.currentTime + 1_000 + asleep },
    )

    private fun sub(type: String, channel: String = "1") =
        EventSubSubscription(type, "2", mapOf("broadcaster_user_id" to channel, "moderator_user_id" to "me"))

    private fun welcome(session: String, keepalive: Int = 300) =
        """{"metadata":{"message_id":"w-$session","message_type":"session_welcome"},
           "payload":{"session":{"id":"$session","keepalive_timeout_seconds":$keepalive}}}"""

    private fun keepalive(id: String) = """{"metadata":{"message_id":"$id","message_type":"session_keepalive"},"payload":{}}"""

    private fun revoked(subscription: String) =
        """{"metadata":{"message_id":"r-$subscription","message_type":"revocation"},"payload":{"subscription":{"id":"$subscription"}}}"""

    private fun cleared(messageId: String) =
        """{"metadata":{"message_id":"$messageId","message_type":"notification","message_timestamp":"2026-11-03T20:00:00Z",
             "subscription_type":"channel.moderate","subscription_version":"2"},
           "payload":{"subscription":{"id":"s"},"event":{"broadcaster_user_id":"1","moderator_user_login":"mod",
             "moderator_user_name":"Mod","action":"clear"}}}"""

    @Test
    fun nothingToHearOpensNoSocket() = runTest {
        val client = client()
        client.update("me", emptyList())
        client.update(null, listOf(sub("channel.moderate")))
        assertTrue(sockets.opened.isEmpty())
    }

    @Test
    fun aMessageSentTwiceArrivesOnce() = runTest {
        val client = client()
        val events = mutableListOf<EventSubDelivery>()
        backgroundScope.launch { client.events.collect { events += it } }
        runCurrent()
        client.update("me", listOf(sub("channel.moderate")))
        val socket = sockets.opened.single()
        socket.receive(welcome("s1"))
        socket.receive(cleared("m1"))
        socket.receive(cleared("m1"))
        socket.receive(cleared("m2"))
        runCurrent()
        assertEquals(listOf("me", "me"), events.map { it.owner })
    }

    @Test
    fun aMovedSessionKeepsItsSubscriptions() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        val old = sockets.opened.single()
        old.receive(welcome("s1"))
        runCurrent()
        old.receive(
            """{"metadata":{"message_id":"r","message_type":"session_reconnect"},
               "payload":{"session":{"id":"s1","reconnect_url":"wss://eventsub.wss.twitch.tv/ws?id=next"}}}""",
        )
        val next = sockets.opened.last()
        assertFalse("the old one stays until the new one is welcomed", old.closed)
        next.receive(welcome("s1"))
        runCurrent()
        assertTrue(old.closed)
        assertEquals(1, apis.getValue("me").subscribed.size)
    }

    @Test
    fun aGapIsReportedOnceAllItsSubscriptionsHaveHadTheirTurnAgain() = runTest {
        val client = client()
        val events = mutableListOf<EventSubDelivery>()
        backgroundScope.launch { client.events.collect { events += it } }
        runCurrent()
        client.update("me", listOf(sub("channel.moderate"), sub("automod.message.hold")))
        val first = sockets.opened.single()
        first.receive(welcome("s1"))
        runCurrent()
        client.update("me", listOf(sub("channel.moderate"), sub("automod.message.hold"), sub("channel.moderate", "2")))
        runCurrent()
        assertEquals("nothing was missed yet", emptyList<EventSubDelivery>(), events)

        first.fail()
        pass(2_000)
        assertEquals("not subscribed yet", emptyList<EventSubDelivery>(), events)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()
        assertEquals(listOf(EventSubDelivery("me", EventSubEvent.GapEnded)), events)
    }

    @Test
    fun aSessionOfAnotherAccountIsNoGap() = runTest {
        val client = client()
        val events = mutableListOf<EventSubDelivery>()
        backgroundScope.launch { client.events.collect { events += it } }
        runCurrent()
        for (owner in listOf("me", "other", "me")) {
            client.update(owner, listOf(sub("channel.moderate")))
            sockets.opened.last().receive(welcome("of-$owner-${sockets.opened.size}"))
            runCurrent()
        }
        assertEquals(emptyList<EventSubDelivery>(), events)
    }

    @Test
    fun anOverdueKeepaliveReplacesTheSocket() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        val first = sockets.opened.single()
        first.receive(welcome("s1", keepalive = 10))
        pass(9_000)
        first.receive(keepalive("k1"))
        pass(10_000 + 15_000 - 1)
        assertFalse(first.cancelled)
        pass(1)
        assertTrue(first.cancelled)
        pass(2_000)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun aSocketThatDiedWhileThePhoneSleptIsReplacedAtOnce() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        val first = sockets.opened.single()
        first.receive(welcome("s1"))
        pass(1_000)
        asleep += 300_000
        client.checkOverdue()
        runCurrent()
        assertFalse("the keepalive may still come", first.cancelled)
        asleep += 14_000
        client.checkOverdue()
        runCurrent()
        assertTrue(first.cancelled)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()
        assertEquals(2, sockets.opened.size)
        assertEquals(listOf("s1", "s2"), apis.getValue("me").subscribed.map { it.second })
    }

    @Test
    fun anAttemptThatCameDueWhileThePhoneSleptIsMadeOnce() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        sockets.opened.single().fail()
        client.checkOverdue()
        assertEquals("not due yet", 1, sockets.opened.size)
        asleep += 2_000
        client.checkOverdue()
        client.checkOverdue()
        pass(5_000)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun afterASleepNoSocketOpensThatIsNotWanted() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        sockets.opened.single().fail()
        client.setNetwork(null)
        asleep += 60 * 60_000
        client.checkOverdue()
        client.setNetwork(1)
        assertEquals(2, sockets.opened.size)
        client.update("me", emptyList())
        asleep += 60 * 60_000
        client.checkOverdue()
        pass(60_000)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun anotherAccountStartsItsOwnSession() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        val first = sockets.opened.single()
        first.receive(welcome("s1"))
        runCurrent()
        client.update("other", listOf(sub("channel.moderate")))
        assertTrue(first.closed)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()
        assertEquals(listOf("channel.moderate" to "s2"), apis.getValue("other").subscribed)
        client.update(null, emptyList())
        assertTrue(sockets.opened.last().closed)
    }

    /** Twitch refuses what goes over its budget, even for a moment. */
    @Test
    fun theOldChannelIsGivenUpBeforeTheNextOneIsAskedFor() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate"), sub("channel.raid", "1")))
        sockets.opened.single().receive(welcome("s1"))
        runCurrent()
        val api = apis.getValue("me")
        api.endingTakesMs = 500

        client.update("me", listOf(sub("channel.moderate"), sub("channel.raid", "2")))
        pass(400)
        assertEquals(1, api.attempts.count { it == "channel.raid" })
        pass(200)
        assertEquals(listOf("channel.raid@s1"), api.ended)
        assertEquals(2, api.attempts.count { it == "channel.raid" })
    }

    /** The budget may be used up by the account's other phones. */
    @Test
    fun withoutRoomForRaidsTheRestIsHeardAllTheSame() = runTest {
        val client = client()
        val events = mutableListOf<EventSubDelivery>()
        backgroundScope.launch { client.events.collect { events += it } }
        client.update("me", listOf(sub("channel.raid"), sub("channel.moderate"), sub("channel.update")))
        val api = apis.getValue("me")
        api.noRoomFor += "channel.raid"
        val socket = sockets.opened.single()
        socket.receive(welcome("s1"))
        runCurrent()
        assertEquals(listOf("channel.moderate", "channel.update"), api.subscribed.map { it.first })

        pass(120_000)
        socket.receive(cleared("m1"))
        runCurrent()
        assertEquals(1, events.size)
        assertEquals(1, sockets.opened.size)
        assertEquals("only what is missing is asked for again", 1, api.attempts.count { it == "channel.moderate" })
        assertTrue("${api.attempts}", api.attempts.count { it == "channel.raid" } in 2..4)
    }

    @Test
    fun aRefusedSubscriptionIsAskedForOncePerSession() = runTest {
        val client = client()
        client.update("me", listOf(sub("automod.message.hold"), sub("channel.moderate")))
        apis.getValue("me").refuse += "automod.message.hold"
        val first = sockets.opened.single()
        first.receive(welcome("s1"))
        pass(4 * 60_000)
        assertEquals(1, apis.getValue("me").attempts.count { it == "automod.message.hold" })
        first.fail()
        pass(2_000)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()
        assertEquals(listOf("channel.moderate" to "s1", "channel.moderate" to "s2"), apis.getValue("me").subscribed)
        assertEquals(2, apis.getValue("me").attempts.count { it == "automod.message.hold" })
    }

    @Test
    fun aRequestOfTheEndedSessionDoesNotHoldUpTheNextOne() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        apis.getValue("me").stalled += "s1"
        val first = sockets.opened.single()
        first.receive(welcome("s1"))
        runCurrent()
        first.fail()
        pass(2_000)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()
        assertEquals(listOf("channel.moderate" to "s2"), apis.getValue("me").subscribed)
    }

    @Test
    fun nothingOfThePreviousAccountArrivesAfterASwitch() = runTest {
        val client = client()
        val events = mutableListOf<EventSubDelivery>()
        backgroundScope.launch { client.events.collect { events += it } }
        runCurrent()
        client.update("me", listOf(sub("channel.moderate")))
        val old = sockets.opened.single()
        old.receive(welcome("s1"))
        client.switchOwner("other")
        old.receive(cleared("m1"))
        runCurrent()
        assertTrue(events.isEmpty())
    }

    @Test
    fun anotherNetworkStartsTheSessionOver() = runTest {
        val client = client()
        client.setNetwork(WIFI)
        client.update("me", listOf(sub("channel.moderate")))
        val first = sockets.opened.single()
        first.receive(welcome("s1"))
        runCurrent()
        client.setNetwork(WIFI)
        assertEquals("the same network keeps the socket", 1, sockets.opened.size)
        // Android reports mobile data before, or without, losing Wi-Fi.
        client.setNetwork(MOBILE)
        assertTrue(first.closed)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()
        assertEquals(listOf("channel.moderate" to "s1", "channel.moderate" to "s2"), apis.getValue("me").subscribed)
    }

    @Test
    fun aFlappingNetworkWaitsHalfAMinuteBetweenRounds() = runTest {
        val client = client()
        client.setNetwork(WIFI)
        client.update("me", listOf(sub("channel.moderate")))
        client.setNetwork(MOBILE)
        assertEquals(2, sockets.opened.size)
        sockets.opened.last().receive(welcome("s2"))
        pass(5_000)
        client.setNetwork(WIFI)
        client.setNetwork(MOBILE)
        client.setNetwork(WIFI)
        assertEquals(2, sockets.opened.size)
        pass(25_000 - 1)
        assertEquals(2, sockets.opened.size)
        pass(1)
        assertEquals(3, sockets.opened.size)
    }

    @Test
    fun aSwitchBackWithinTheWaitKeepsTheSocket() = runTest {
        val client = client()
        client.setNetwork(WIFI)
        client.update("me", listOf(sub("channel.moderate")))
        client.setNetwork(MOBILE)
        sockets.opened.last().receive(welcome("s2"))
        pass(5_000)
        client.setNetwork(WIFI)
        client.setNetwork(MOBILE)
        pass(60_000)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun anotherNetworkEndsTheWaitAfterAFailure() = runTest {
        val client = client()
        client.setNetwork(WIFI)
        client.update("me", listOf(sub("channel.moderate")))
        repeat(5) {
            sockets.opened.last().fail()
            pass(70_000)
        }
        sockets.opened.last().fail()
        val before = sockets.opened.size
        client.setNetwork(MOBILE)
        assertEquals(before + 1, sockets.opened.size)
    }

    @Test
    fun aMovedSessionKeepsTheNetworkItMovedOn() = runTest {
        val client = client()
        client.setNetwork(WIFI)
        client.update("me", listOf(sub("channel.moderate")))
        client.setNetwork(MOBILE)
        val onMobile = sockets.opened.last()
        onMobile.receive(welcome("s2"))
        pass(5_000)
        client.setNetwork(WIFI)
        onMobile.receive(
            """{"metadata":{"message_id":"r","message_type":"session_reconnect"},
               "payload":{"session":{"id":"s2","reconnect_url":"wss://eventsub.wss.twitch.tv/ws?id=next"}}}""",
        )
        val moved = sockets.opened.last()
        moved.receive(welcome("s2"))
        pass(60_000)
        assertFalse("the moved socket is on Wi-Fi already", moved.closed)
        assertEquals(3, sockets.opened.size)
    }

    /** The token ran out and is renewed by the next request that asks for it. */
    @Test
    fun aRefusedTokenIsTriedAgain() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        val api = apis.getValue("me")
        api.answer = HttpException(401, """{"message":"Invalid OAuth token"}""")
        sockets.opened.single().receive(welcome("s1"))
        runCurrent()
        assertEquals(1, api.attempts.size)
        api.answer = null
        pass(30_000)
        assertEquals(listOf("channel.moderate" to "s1"), api.subscribed)
    }

    @Test
    fun aMissingPermissionIsNotAskedForAgainUntilTheNextLogin() = runTest {
        val client = client()
        client.switchOwner("me", "old")
        client.update("me", listOf(sub("channel.moderate")))
        val api = apis.getValue("me")
        api.answer = HttpException(401, """{"message":"Missing scope: channel:moderate"}""")
        sockets.opened.single().receive(welcome("s1"))
        pass(4 * 60_000)
        assertEquals(1, api.attempts.size)
        api.answer = null
        client.switchOwner("me", "old")
        runCurrent()
        assertEquals("the same login may do no more than before", 1, api.attempts.size)
        client.switchOwner("me", "new")
        runCurrent()
        assertEquals("on the socket it has", listOf("channel.moderate" to "s1"), api.subscribed)
    }

    @Test
    fun aRefusalOfTheOldLoginDoesNotHoldBackTheNewOne() = runTest {
        val client = client()
        client.switchOwner("me", "old")
        client.update("me", listOf(sub("channel.moderate")))
        val api = apis.getValue("me")
        api.answer = HttpException(401, """{"message":"Missing scope: channel:moderate"}""")
        api.whileAsking = {
            api.whileAsking = {}
            api.answer = null
            client.switchOwner("me", "new")
        }
        sockets.opened.single().receive(welcome("s1"))
        runCurrent()
        assertEquals(listOf("channel.moderate" to "s1"), api.subscribed)
    }

    /** Logging in again revokes the old login once the new one is in use. */
    @Test
    fun whatEndsWithTheOldLoginIsAskedForWithTheNewOne() = runTest {
        val client = client()
        client.switchOwner("me", "old")
        client.update("me", listOf(sub("channel.moderate")))
        val api = apis.getValue("me")
        sockets.opened.single().receive(welcome("s1"))
        runCurrent()
        client.switchOwner("me", "new")
        sockets.opened.single().receive(revoked("channel.moderate@s1"))
        runCurrent()
        assertEquals(2, api.subscribed.size)

        sockets.opened.single().receive(revoked("channel.moderate@s1"))
        pass(4 * 60_000)
        assertEquals("the new login may not either", 2, api.subscribed.size)
    }

    @Test
    fun aRoundThatWorkedStartsTheNextWaitOver() = runTest {
        val client = client()
        val api = FakeApi().also { apis["me"] = it }
        client.update("me", listOf(sub("channel.moderate")))
        api.answer = HttpException(503, "")
        sockets.opened.single().receive(welcome("s1", keepalive = 600))
        pass(30_000 + 60_000)
        assertEquals(3, api.attempts.size)
        api.answer = null
        pass(120_000)
        assertEquals(1, api.subscribed.size)

        api.answer = HttpException(503, "")
        client.update("me", listOf(sub("channel.moderate"), sub("automod.message.hold")))
        runCurrent()
        api.answer = null
        pass(30_000)
        assertEquals(2, api.subscribed.size)
    }

    @Test
    fun aNewLoginOpensTheSocketTwitchClosedAsUnused() = runTest {
        val client = client()
        client.switchOwner("me", "old")
        client.update("me", listOf(sub("channel.moderate")))
        apis.getValue("me").refuse += "channel.moderate"
        val first = sockets.opened.single()
        first.receive(welcome("s1"))
        runCurrent()
        first.listener.onClosing(first, UNUSED, "connection unused")
        pass(10 * 60_000)
        assertEquals("nothing to hear, so nothing is opened", 1, sockets.opened.size)
        apis.getValue("me").refuse.clear()
        client.switchOwner("me", "new")
        assertEquals(2, sockets.opened.size)
        sockets.opened.last().receive(welcome("s2"))
        runCurrent()
        assertEquals(listOf("channel.moderate" to "s2"), apis.getValue("me").subscribed)
    }

    @Test
    fun anotherAccountIsNotHeldBackByTheLastOnesUnusedSocket() = runTest {
        val client = client()
        client.update("me", listOf(sub("channel.moderate")))
        apis.getValue("me").refuse += "channel.moderate"
        val first = sockets.opened.single()
        first.receive(welcome("s1"))
        runCurrent()
        first.listener.onClosing(first, UNUSED, "connection unused")
        client.update("other", listOf(sub("channel.moderate")))
        assertEquals(2, sockets.opened.size)
    }

    private companion object {
        /** Twitch's close code for a socket without subscriptions. */
        const val UNUSED = 4003
        const val WIFI = 100L
        const val MOBILE = 200L
    }
}
