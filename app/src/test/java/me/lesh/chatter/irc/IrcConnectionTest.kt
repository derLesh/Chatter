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
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Waits and the watchdog, on a phone started a second ago. Its clock is nowhere near the time of
 * day, so a place that mixed the two up would wait forever or not at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IrcConnectionTest {
    private val sockets = FakeWebSockets()

    /** How long the phone slept. The clock counts it, waits do not. */
    private var asleep = 0L

    private fun TestScope.connection() =
        IrcConnection(sockets, backgroundScope, clock = { testScheduler.currentTime + 1_000 + asleep })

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

    private val FakeWebSockets.Socket.pings get() = sent.count { it.startsWith("PING ") }

    /** Without the check, the watchdog replaces it only once its own six minutes have passed. */
    @Test
    fun openingTheAppFindsAConnectionThatDiedWhileThePhoneSlept() = runTest {
        val irc = connection()
        val socket = irc.connected()
        pass(10_000)
        asleep += 2 * 60 * 60_000
        irc.retryNow()
        irc.checkAliveIfQuiet()
        assertEquals(1, socket.pings)
        pass(9_999)
        assertFalse(socket.cancelled)
        pass(1)
        assertTrue(socket.cancelled)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun aSlowAnswerAfterOpeningTheAppKeepsTheConnection() = runTest {
        val irc = connection()
        val socket = irc.connected()
        pass(10_000)
        asleep += 60 * 60_000
        irc.checkAliveIfQuiet()
        pass(8_000)
        socket.receive(":tmi.twitch.tv PONG tmi.twitch.tv :chatter\r\n")
        pass(60_000)
        assertFalse(socket.cancelled)
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun openingTheAppAsksOnlyAQuietConnectionAndOnlyOnce() = runTest {
        val irc = connection()
        val socket = irc.connected()
        pass(29_999)
        irc.checkAliveIfQuiet()
        assertEquals("something came a moment ago", 0, socket.pings)
        pass(1)
        irc.checkAliveIfQuiet()
        irc.checkAliveIfQuiet()
        irc.checkAlive()
        assertEquals("one check at a time", 1, socket.pings)
    }

    @Test
    fun openingTheAppAsksNothingWithoutAConnection() = runTest {
        val irc = connection()
        irc.setNetwork(WIFI, validated = true)
        val first = irc.connected()
        pass(60_000)
        first.fail()
        irc.checkAliveIfQuiet()
        pass(3_000)
        val connecting = sockets.opened.last()
        asleep += 60_000
        irc.checkAliveIfQuiet()
        irc.setNetwork(null, validated = false)
        irc.checkAliveIfQuiet()
        pass(60_000)
        assertEquals(0, first.pings + connecting.pings)
        assertEquals(2, sockets.opened.size)
    }

    /** Android reports the new network right after the phone woke up, while the check still waits. */
    @Test
    fun aNetworkSwitchDuringTheCheckReplacesTheConnectionOnce() = runTest {
        val irc = connection()
        irc.setNetwork(WIFI, validated = true)
        val onWifi = irc.connected()
        pass(10_000)
        asleep += 60 * 60_000
        irc.checkAliveIfQuiet()
        irc.setNetwork(MOBILE, validated = true)
        assertTrue(onWifi.cancelled)
        val onMobile = sockets.opened.last()
        onMobile.welcomes()
        irc.checkAliveIfQuiet()
        pass(20_000)
        assertFalse(onMobile.cancelled)
        assertEquals("the new one needs no check", 0, onMobile.pings)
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
    fun aJoinCountsAsConfirmedForThisConnectionOnly() = runTest {
        val irc = connection()
        listOf("a", "b").forEach(irc::join)
        val first = irc.connected()
        assertEquals(emptySet<String>(), irc.confirmedJoins.value)
        listOf("a", "b", "left").forEach { first.receive("@room-id=1 :tmi.twitch.tv ROOMSTATE #$it\r\n") }
        assertEquals(setOf("a", "b"), irc.confirmedJoins.value)
        irc.part("b")
        assertEquals(setOf("a"), irc.confirmedJoins.value)
        first.fail()
        assertEquals(emptySet<String>(), irc.confirmedJoins.value)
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

    private fun FakeWebSockets.Socket.welcomes() = receive(":tmi.twitch.tv 001 justinfan :Welcome, GLHF!\r\n")

    @Test
    fun anotherNetworkReplacesAConnectedSocket() = runTest {
        val irc = connection()
        irc.setNetwork(WIFI, validated = true)
        irc.join("forsen")
        val onWifi = irc.connected()
        irc.setNetwork(WIFI, validated = true)
        assertEquals("the same network keeps the socket", 1, sockets.opened.size)
        // Android reports mobile data before, or without, losing Wi-Fi.
        irc.setNetwork(MOBILE, validated = true)
        assertTrue(onWifi.cancelled)
        assertEquals(ConnectionState.Connecting, irc.state.value)
        val onMobile = sockets.opened.last()
        onMobile.welcomes()
        assertEquals(ConnectionState.Connected, irc.state.value)
        assertTrue("JOIN #forsen" in onMobile.sent)
        // What the old one still reports changes nothing.
        onWifi.fail()
        assertEquals(ConnectionState.Connected, irc.state.value)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun losingTheNetworkEndsAConnectedSocketUntilItIsBack() = runTest {
        val irc = connection()
        irc.setNetwork(WIFI, validated = true)
        val socket = irc.connected()
        irc.setNetwork(null, validated = false)
        assertTrue(socket.cancelled)
        assertEquals(ConnectionState.WaitingForNetwork, irc.state.value)
        assertFalse(irc.sendMessage("justinfan12345", "forsen", "hi", null))
        pass(60 * 60_000)
        irc.connectAnonymously()
        assertEquals("nothing is tried without a network", 1, sockets.opened.size)
        assertEquals(ConnectionState.WaitingForNetwork, irc.state.value)
        irc.setNetwork(MOBILE, validated = true)
        assertEquals(2, sockets.opened.size)
    }

    @Test
    fun aFlappingNetworkWaitsHalfAMinuteBetweenConnections() = runTest {
        val irc = connection()
        irc.setNetwork(WIFI, validated = true)
        irc.connected()
        irc.setNetwork(MOBILE, validated = true)
        sockets.opened.last().welcomes()
        pass(5_000)
        irc.setNetwork(WIFI, validated = true)
        irc.setNetwork(MOBILE, validated = true)
        irc.setNetwork(WIFI, validated = true)
        pass(25_000 - 1)
        assertEquals(2, sockets.opened.size)
        pass(1)
        assertEquals(3, sockets.opened.size)
    }

    @Test
    fun aWaitingSwitchEndsWithTheConnection() = runTest {
        val irc = connection()
        irc.setNetwork(WIFI, validated = true)
        irc.connected()
        irc.setNetwork(MOBILE, validated = true)
        irc.setNetwork(WIFI, validated = true)
        irc.disconnect()
        pass(60_000)
        assertEquals(2, sockets.opened.size)
        assertEquals(ConnectionState.Disconnected, irc.state.value)
    }

    @Test
    fun aSwitchDuringTheWaitAfterAFailureTriesAtOnce() = runTest {
        val irc = connection()
        irc.setNetwork(WIFI, validated = true)
        irc.connectAnonymously()
        repeat(5) {
            sockets.opened.last().fail()
            pass(33_000)
        }
        sockets.opened.last().fail()
        val before = sockets.opened.size
        irc.setNetwork(MOBILE, validated = true)
        assertEquals(before + 1, sockets.opened.size)
    }

    /** The welcome was read off the socket right before the user closed the connection. */
    @Test
    fun aWelcomeAfterDisconnectingConnectsNothing() = runTest {
        val irc = connection()
        irc.connectAnonymously()
        val socket = sockets.opened.single()
        irc.disconnect()
        socket.welcomes()
        assertEquals(ConnectionState.Disconnected, irc.state.value)
        pass(10 * 60_000)
        assertEquals("no watchdog was started for it", 1, sockets.opened.size)
    }

    /**
     * Frames are read on the socket's thread while an account switch runs on another. In between
     * the old socket's welcome must not count for the new one, which has not logged in yet.
     */
    @Test
    fun aWelcomeRacingAnAccountSwitchNeverConnectsTheNewSocket() = runTest {
        repeat(200) { round ->
            val irc = connection()
            irc.connect("mila", "a")
            val old = sockets.opened.last()
            val start = CountDownLatch(1)
            val reader = thread {
                start.await()
                old.welcomes()
            }
            start.countDown()
            irc.connect("bytebaron", "b")
            reader.join()
            assertEquals("round $round", ConnectionState.Connecting, irc.state.value)
            assertTrue(sockets.opened.last().sent.isEmpty())
            irc.disconnect()
        }
    }

    @Test
    fun aRefusedLoginOfTheLastAccountLeavesTheNewOneAlone() = runTest {
        val irc = connection()
        irc.connect("mila", "a")
        val old = sockets.opened.single()
        irc.connect("bytebaron", "b")
        old.receive(":tmi.twitch.tv NOTICE * :Login authentication failed\r\n")
        assertEquals(ConnectionState.Connecting, irc.state.value)
        sockets.opened.last().receive(":tmi.twitch.tv NOTICE * :Login authentication failed\r\n")
        assertEquals(ConnectionState.AuthFailed, irc.state.value)
    }

    /** After hours away the account is shown with the token that ran out, and renewed a moment later. */
    @Test
    fun aTokenRenewedWhileConnectingIsTheOneThatLogsIn() = runTest {
        val irc = connection()
        irc.connect("mila", "old")
        irc.connect("mila", "new")
        assertEquals(2, sockets.opened.size)
        sockets.opened.first().receive(":tmi.twitch.tv NOTICE * :Login authentication failed\r\n")
        assertEquals(ConnectionState.Connecting, irc.state.value)

        sockets.opened.last().welcomes()
        assertEquals(ConnectionState.Connected, irc.state.value)
        irc.connect("mila", "newer")
        assertEquals("a running session stays", 2, sockets.opened.size)
    }

    @Test
    fun theSilenceOfTheLastSocketDoesNotCountAgainstTheNext() = runTest {
        val irc = connection()
        irc.connected()
        pass(5 * 60_000)
        irc.disconnect()
        pass(5 * 60_000)
        val next = irc.connected()
        pass(6 * 60_000 - 1)
        assertFalse(next.cancelled)
        pass(1)
        assertTrue(next.cancelled)
        assertEquals(3, sockets.opened.size)
    }

    @Test
    fun aHandshakeThatNeverAnswersIsReplaced() = runTest {
        val irc = connection()
        irc.connectAnonymously()
        val socket = sockets.opened.single()
        pass(60_000)
        assertTrue(socket.cancelled)
        assertTrue(sockets.opened.size > 1)
    }

    private companion object {
        const val WIFI = 100L
        const val MOBILE = 200L
    }
}
