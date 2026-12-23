package me.lesh.chatter.irc

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.testing.FakeWebSockets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Waits and the watchdog, on a phone started a second ago. Its clock is nowhere near the time of
 * day, so a place that mixed the two up would wait forever or not at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IrcConnectionTest {
    private val sockets = FakeWebSockets()

    private fun TestScope.connection() =
        IrcConnection(sockets, backgroundScope, clock = { testScheduler.currentTime + 1_000 })

    private fun IrcConnection.connected(): FakeWebSockets.Socket {
        connectAnonymously()
        return sockets.opened.last().also { it.receive(":tmi.twitch.tv 001 justinfan :Welcome, GLHF!\r\n") }
    }

    private fun TestScope.pass(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun aSilentConnectionIsReplacedAfterSixMinutes() = runTest {
        val irc = connection()
        val first = irc.connected()
        pass(5 * 60_000)
        first.receive("PING :tmi.twitch.tv\r\n")
        pass(6 * 60_000 - 1)
        assertFalse("the PING counts as life", first.cancelled)
        pass(1)
        assertTrue(first.cancelled)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun anAnsweredCheckKeepsTheConnection() = runTest {
        val irc = connection()
        val socket = irc.connected()
        pass(10_000)
        irc.checkAlive()
        pass(1_000)
        socket.receive(":tmi.twitch.tv PONG tmi.twitch.tv :alive\r\n")
        pass(10_000)
        assertFalse(socket.cancelled)
    }

    @Test
    fun anUnansweredCheckReplacesTheConnection() = runTest {
        val irc = connection()
        val socket = irc.connected()
        pass(10_000)
        irc.checkAlive()
        pass(4_999)
        assertFalse(socket.cancelled)
        pass(1)
        assertTrue(socket.cancelled)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun joinsBeyondTheLimitFollowTenSecondsLater() = runTest {
        val irc = connection()
        (1..25).forEach { irc.join("c$it") }
        val socket = irc.connected()
        fun joined() = socket.sent.filter { it.startsWith("JOIN ") }.sumOf { it.split(',').size }
        assertEquals(20, joined())
        pass(9_999)
        assertEquals(20, joined())
        pass(1)
        assertEquals(25, joined())
    }

    /** Opening the app connects without waiting for the next try. Failing too, that must not be the last one. */
    @Test
    fun aFailedConnectDuringTheWaitIsTriedAgain() = runTest {
        val irc = connection()
        irc.connectAnonymously()
        repeat(7) {
            sockets.opened.last().fail()
            pass(32_000)
        }
        sockets.opened.last().fail()
        irc.connectAnonymously()
        val opened = sockets.opened.size
        sockets.opened.last().fail()
        pass(32_000)
        assertEquals(opened + 1, sockets.opened.size)
    }
}
