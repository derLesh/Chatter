package me.lesh.chatter.emotes

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.testing.FakeWebSockets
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
}
