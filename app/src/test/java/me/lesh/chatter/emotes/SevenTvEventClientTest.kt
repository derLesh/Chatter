package me.lesh.chatter.emotes

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.testing.FakeWebSockets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SevenTvEventClientTest {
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

    @Test
    fun firstHelloAfterStartIsNoReconnect() = runTest {
        val (sockets, client, reconnects) = connectedClient()

        assertEquals(1, sockets.opened.size)
        assertEquals(0, reconnects())
        client.stop()
    }

    @Test
    fun lostConnectionThatComesBackIsAReconnect() = runTest {
        val (sockets, client, reconnects) = connectedClient()

        sockets.opened.single().receive("""{"op":7}""")
        advanceTimeBy(2_001)
        runCurrent()
        sockets.opened.last().receive(HELLO)
        runCurrent()

        assertEquals(2, sockets.opened.size)
        assertEquals(1, reconnects())
        client.stop()
    }

    @Test
    fun startWhileConnectedKeepsTheSocketAndTheNextReconnect() = runTest {
        val (sockets, client, reconnects) = connectedClient()

        // Back in the app within the grace period: the connection never stopped.
        client.start()
        assertEquals(1, sockets.opened.size)
        assertFalse(sockets.opened.single().closed)
        client.setNetwork(false)
        client.setNetwork(true)
        sockets.opened.last().receive(HELLO)
        runCurrent()

        assertEquals(2, sockets.opened.size)
        assertEquals(1, reconnects())
        client.stop()
    }

    @Test
    fun startDuringTheWaitBeforeAReconnectKeepsTheWait() = runTest {
        val (sockets, client, reconnects) = connectedClient()

        sockets.opened.single().receive("""{"op":7}""")
        runCurrent()
        client.start()
        assertEquals(1, sockets.opened.size)
        advanceTimeBy(2_001)
        runCurrent()
        assertEquals(2, sockets.opened.size)
        sockets.opened.last().receive(HELLO)
        runCurrent()

        assertEquals(1, reconnects())
        client.stop()
    }

    @Test
    fun startAfterStopIsAFreshConnection() = runTest {
        val (sockets, client, reconnects) = connectedClient()

        client.stop()
        assertTrue(sockets.opened.single().closed)
        client.start()
        sockets.opened.last().receive(HELLO)
        runCurrent()

        assertEquals(2, sockets.opened.size)
        assertEquals(0, reconnects())
        client.stop()
    }

    private data class Connected(val sockets: FakeWebSockets, val client: SevenTvEventClient, val reconnects: () -> Int)

    /** A started client whose first socket got its hello, and a count of [SevenTvEventClient.reconnected]. */
    private fun TestScope.connectedClient(): Connected {
        val sockets = FakeWebSockets()
        val client = SevenTvEventClient(sockets, backgroundScope, clock = { testScheduler.currentTime + 1_000 })
        client.setSubscriptions(setOf(SevenTvSubscription.ofObject("emote_set.update", "set")))
        var reconnects = 0
        backgroundScope.launch { client.reconnected.collect { reconnects++ } }
        runCurrent()
        client.start()
        sockets.opened.single().receive(HELLO)
        runCurrent()
        return Connected(sockets, client) { reconnects }
    }

    private companion object {
        const val HELLO = """{"op":1,"d":{"heartbeat_interval":25000}}"""
    }
}
