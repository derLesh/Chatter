package me.lesh.chatter.irc

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.chat.Rooms
import me.lesh.chatter.testing.FakeWebSockets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Waits and the watchdog, on a phone started a second ago. Its clock is nowhere near the time of
 * day, so a place that mixed the two up would wait forever or not at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IrcConnectionTest {
    private val sockets = FakeWebSockets()

    private fun TestScope.connection(onDisconnect: () -> Unit = {}) =
        IrcConnection(sockets, backgroundScope, clock = { testScheduler.currentTime + 1_000 }, onDisconnect = onDisconnect)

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

    @Test
    fun aSendWaitsForFreshRoomStateAfterTheOldSocketCloses() = runTest {
        val rooms = Rooms()
        val irc = connection(rooms::disconnected)
        val first = irc.connected()
        rooms.onRoomState("forsen", emptyMap())
        assertEquals(setOf("forsen"), rooms.ready.value)

        first.listener.onFailure(first, IOException("gone"), null)

        assertEquals(emptySet<String>(), rooms.ready.value)
        var sent = false
        val waiting = backgroundScope.launch {
            rooms.ready.first { "forsen" in it }
            sent = true
        }
        runCurrent()
        assertFalse("the previous ROOMSTATE must not release the send", sent)

        pass(2_000)
        val second = sockets.opened.last()
        second.receive(":tmi.twitch.tv 001 justinfan :Welcome, GLHF!\r\n")
        rooms.onRoomState("forsen", emptyMap())
        waiting.join()
        assertTrue(sent)
    }

    @Test
    fun disconnectingAndTwitchClosingBothInvalidateReadiness() = runTest {
        var disconnects = 0
        val irc = connection { disconnects++ }
        val first = irc.connected()
        assertEquals("opening a socket is not a disconnect", 0, disconnects)
        first.listener.onClosed(first, 1000, "done")
        assertEquals(1, disconnects)

        irc.disconnect()
        assertEquals("an already closed socket is not invalidated twice", 1, disconnects)

        pass(2_000)
        irc.connected()
        irc.disconnect()
        assertEquals(2, disconnects)
    }
}
