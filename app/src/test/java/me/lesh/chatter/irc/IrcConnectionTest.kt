package me.lesh.chatter.irc

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.chat.ChatWindows
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.pass
import okhttp3.Protocol
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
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
    fun onlyTwitchsPingIsToldOn() = runTest {
        val irc = connection()
        var told = 0
        backgroundScope.launch { irc.pings.collect { told++ } }
        runCurrent()
        val socket = irc.connected()
        socket.receive(":a!a@a PRIVMSG #c :PING\r\n")
        socket.receive(":tmi.twitch.tv PONG tmi.twitch.tv :chatter\r\n")
        runCurrent()
        assertEquals(0, told)
        socket.receive("PING :tmi.twitch.tv\r\n")
        runCurrent()
        assertEquals(1, told)
        assertTrue("PONG :tmi.twitch.tv" in socket.sent)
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
    fun aConnectionThatDiedWhileThePhoneSleptIsReplacedAtOnce() = runTest {
        val irc = connection()
        val socket = irc.connected()
        pass(2_000)
        asleep += 6 * 60_000 - 2_001
        irc.checkOverdue()
        runCurrent()
        assertFalse("the silence is still allowed", socket.cancelled)
        asleep += 1
        irc.checkOverdue()
        runCurrent()
        assertTrue(socket.cancelled)
        assertEquals(2, sockets.opened.size)
        sockets.opened.last().welcomes()
        assertEquals(ConnectionState.Connected, irc.state.value)
    }

    @Test
    fun aLoginThatGotNoAnswerWhileThePhoneSleptIsTriedAgainAtOnce() = runTest {
        val irc = connection()
        irc.connectAnonymously()
        val socket = sockets.opened.single()
        irc.checkOverdue()
        runCurrent()
        assertFalse(socket.cancelled)
        asleep += 20_000
        irc.checkOverdue()
        runCurrent()
        assertTrue(socket.cancelled)
        assertEquals(2, sockets.opened.size)
    }

    /** What ends the five minutes between attempts must not start them over with short waits. */
    @Test
    fun anAttemptThatCameDueWhileThePhoneSleptIsMadeOnceAndTheWaitsStayLong() = runTest {
        val irc = connection()
        irc.connectAnonymously()
        repeat(20) {
            sockets.opened.last().fail()
            pass(5 * 60_000 + 1_000)
        }
        sockets.opened.last().fail()
        val before = sockets.opened.size
        asleep += 4 * 60_000
        irc.checkOverdue()
        assertEquals("not due yet", before, sockets.opened.size)
        asleep += 61_000
        irc.checkOverdue()
        irc.checkOverdue()
        assertEquals(before + 1, sockets.opened.size)
        sockets.opened.last().fail()
        pass(5 * 60_000 - 1)
        assertEquals(before + 1, sockets.opened.size)
        pass(1_001)
        assertEquals(before + 2, sockets.opened.size)
    }

    @Test
    fun afterASleepNothingIsTriedWithoutANetworkOrALogin() = runTest {
        val irc = connection()
        irc.setNetwork(WIFI, validated = true)
        irc.connected()
        irc.setNetwork(null, validated = false)
        asleep += 60 * 60_000
        irc.checkOverdue()
        assertEquals(1, sockets.opened.size)
        irc.setNetwork(WIFI, validated = true)
        sockets.opened.last().receive(":tmi.twitch.tv NOTICE * :Login authentication failed\r\n")
        asleep += 60 * 60_000
        irc.checkOverdue()
        irc.disconnect()
        irc.checkOverdue()
        pass(60_000)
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

    private fun TestScope.look(irc: IrcConnection, windows: ChatWindows = ChatWindows()) = windows.also {
        it.setVisible(APP, visible = true, channels = emptySet())
        backgroundScope.launch { irc.watchWhile(it.anyVisible) }
        runCurrent()
    }

    private fun FakeWebSockets.Socket.opens() = listener.onOpen(this, response(101))

    private fun FakeWebSockets.Socket.answers() = receive(":tmi.twitch.tv PONG tmi.twitch.tv :chatter\r\n")

    @Test
    fun aConnectionThatDiesOnScreenIsReplacedOnceAnotherOpens() = runTest {
        val irc = connection()
        look(irc)
        val dead = irc.connected()
        pass(17_000)
        dead.receive(":a!a@a PRIVMSG #c :hi\r\n")
        pass(40_000)
        assertEquals(1, dead.pings)
        assertFalse(dead.cancelled)
        val other = sockets.opened.last()
        other.opens()
        pass(1)
        assertTrue(dead.cancelled)
        assertTrue("it only asked whether Twitch can be reached", other.cancelled && other.sent.isEmpty())
        assertEquals(3, sockets.opened.size)
        sockets.opened.last().welcomes()
        assertEquals(ConnectionState.Connected, irc.state.value)
    }

    @Test
    fun aConnectionThatDiesOnScreenIsGivenUpWithinAMinuteWithoutAnyOther() = runTest {
        val irc = connection()
        look(irc)
        val dead = irc.connected()
        pass(59_999)
        assertFalse(dead.cancelled)
        pass(1)
        assertTrue(dead.cancelled)
        assertEquals(ConnectionState.Connecting, irc.state.value)
    }

    @Test
    fun aSilentChatOnScreenCostsOnePingPerHalfMinute() = runTest {
        val irc = connection()
        look(irc)
        val socket = irc.connected()
        repeat(60 * 60) {
            val before = socket.pings
            pass(1_000)
            if (socket.pings > before) socket.answers()
        }
        assertTrue("${socket.pings} in an hour", socket.pings in 110..120)
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun aChatThatTalksIsNotCheckedOnScreen() = runTest {
        val irc = connection()
        look(irc)
        val socket = irc.connected()
        repeat(20) {
            pass(29_000)
            socket.receive(":a!a@a PRIVMSG #c :hi\r\n")
        }
        assertEquals(0, socket.pings)
    }

    @Test
    fun anAnswerThatTakesTwentyFiveSecondsKeepsTheConnectionOnScreen() = runTest {
        val irc = connection()
        look(irc)
        val socket = irc.connected()
        repeat(10) {
            val before = socket.pings
            while (socket.pings == before) pass(1_000)
            pass(24_000)
            val second = sockets.opened.last()
            assertFalse(second.cancelled)
            socket.answers()
            runCurrent()
            assertTrue("the answer ends the second connection", second.cancelled)
            second.opens()
        }
        pass(20_000)
        assertFalse(socket.cancelled)
        assertEquals(ConnectionState.Connected, irc.state.value)
    }

    @Test
    fun onlyTheLastOfTwoWindowsEndsTheChecks() = runTest {
        val irc = connection()
        val windows = look(irc)
        windows.setVisible(BUBBLE, visible = true, channels = emptySet(), inBubble = true)
        val socket = irc.connected()
        pass(30_000)
        assertEquals("two windows, one PING", 1, socket.pings)
        socket.answers()
        windows.setVisible(APP, visible = false, channels = emptySet())
        pass(30_000)
        assertEquals(2, socket.pings)
        socket.answers()
        windows.setVisible(BUBBLE, visible = false, channels = emptySet())
        pass(5 * 60_000)
        assertEquals("nothing in the background", 2, socket.pings)
    }

    @Test
    fun theScreenTurnedOnAfterHoursAsksAtOnceAndOnlyOnce() = runTest {
        val irc = connection()
        val windows = look(irc)
        val socket = irc.connected()
        windows.setVisible(APP, visible = false, channels = emptySet())
        runCurrent()
        asleep += 3 * 60 * 60_000
        windows.setVisible(APP, visible = true, channels = emptySet())
        pass(9_999)
        assertEquals(1, socket.pings)
        assertFalse(socket.cancelled)
        pass(1)
        assertTrue(socket.cancelled)
    }

    /** The answered check still counts down when the message goes unconfirmed. */
    @Test
    fun aSentMessageIsCheckedAlsoRightAfterACheckOnScreen() = runTest {
        val irc = connection()
        look(irc)
        val socket = irc.connected()
        pass(30_000)
        socket.answers()
        pass(3_000)
        irc.checkAlive()
        assertEquals(2, socket.pings)
        pass(4_999)
        assertFalse(socket.cancelled)
        pass(1)
        assertTrue(socket.cancelled)
    }

    @Test
    fun aSentMessageShortensACheckOnScreenThatStillWaits() = runTest {
        val irc = connection()
        look(irc)
        val socket = irc.connected()
        pass(32_000)
        irc.checkAlive()
        assertEquals("the first PING still waits for its answer", 1, socket.pings)
        pass(5_000)
        assertTrue(socket.cancelled)
        assertEquals(2, sockets.opened.size)
    }

    /** Every attempt ends in [ending], for an hour. Returns how many there were in its last ten minutes. */
    private fun TestScope.attemptsOnScreen(ending: FakeWebSockets.Socket.() -> Unit): Int {
        val irc = connection()
        look(irc)
        irc.connectAnonymously()
        var ended = 0
        var before = 0
        repeat(60 * 60) { second ->
            if (second == 50 * 60) before = ended
            if (sockets.opened.size > ended) sockets.opened[ended++].ending()
            pass(1_000)
        }
        return ended - before
    }

    @Test
    fun onScreenNoAttemptWaitsLongerThanHalfAMinute() = runTest {
        val attempts = attemptsOnScreen { fail() }
        assertTrue("$attempts in ten minutes", attempts in 19..21)
    }

    @Test
    fun onScreenAnErrorTwitchAnsweredWithIsWaitedOut() = runTest {
        val attempts = attemptsOnScreen { refuse(429) }
        assertTrue("$attempts in ten minutes", attempts in 1..2)
    }

    @Test
    fun openingTheAppAfterALongOutageStartsTheWaitsOver() = runTest {
        val irc = connection()
        irc.connectAnonymously()
        repeat(20) {
            sockets.opened.last().fail()
            pass(5 * 60_000 + 1_000)
        }
        sockets.opened.last().fail()
        pass(60_000)
        val before = sockets.opened.size
        look(irc)
        assertEquals("tries at once", before + 1, sockets.opened.size)
        sockets.opened.last().fail()
        pass(2_000)
        assertEquals("and again a moment later", before + 2, sockets.opened.size)
    }

    @Test
    fun aNetworkSwitchWhileTheSecondConnectionOpensLeavesOnlyTheNewOne() = runTest {
        val irc = connection()
        look(irc)
        irc.setNetwork(WIFI, validated = true)
        irc.join("forsen")
        val onWifi = irc.connected()
        onWifi.receive(":tmi.twitch.tv ROOMSTATE #forsen\r\n")
        pass(45_000)
        val second = sockets.opened.last()
        assertEquals(2, sockets.opened.size)
        irc.setNetwork(MOBILE, validated = true)
        runCurrent()
        // Its handshake was done just before it was cancelled.
        second.opens()
        val onMobile = sockets.opened.last()
        onMobile.welcomes()
        onMobile.receive(":tmi.twitch.tv ROOMSTATE #forsen\r\n")
        pass(29_000)
        assertEquals(listOf(onMobile), sockets.opened.filterNot { it.cancelled })
        assertEquals(3, sockets.opened.size)
        assertEquals(ConnectionState.Connected, irc.state.value)
        assertEquals(listOf(1, 0, 1), listOf(onWifi, second, onMobile).map { socket -> socket.sent.count { it == "JOIN #forsen" } })
    }

    @Test
    fun onScreenNothingIsTriedWithoutANetworkOrALogin() = runTest {
        val irc = connection()
        look(irc)
        pass(60_000)
        irc.setNetwork(WIFI, validated = true)
        irc.connect("mila", "token")
        sockets.opened.single().receive(":tmi.twitch.tv NOTICE * :Login authentication failed\r\n")
        pass(10 * 60_000)
        assertEquals("a refused login is not repeated", 1, sockets.opened.size)
        irc.connect("mila", "new")
        sockets.opened.last().welcomes()
        irc.setNetwork(null, validated = false)
        pass(10 * 60_000)
        irc.disconnect()
        irc.setNetwork(WIFI, validated = true)
        pass(10 * 60_000)
        assertEquals(2, sockets.opened.size)
        assertEquals(ConnectionState.Disconnected, irc.state.value)
    }

    @Test
    fun anAccountSwitchOrALogoutDuringACheckEndsIt() = runTest {
        val irc = connection()
        look(irc)
        irc.connect("mila", "token")
        val first = sockets.opened.last().also { it.welcomes() }
        pass(45_000)
        assertEquals(1, first.pings)
        val other = sockets.opened.last()
        irc.connect("otto", "token")
        pass(1)
        assertTrue(other.cancelled)
        other.opens()
        val second = sockets.opened.last().also { it.welcomes() }
        pass(29_000)
        assertFalse("the check of the first account", second.cancelled)
        assertEquals(0, second.pings)
        pass(5_000)
        assertEquals(1, second.pings)
        irc.disconnect()
        pass(60_000)
        assertEquals(3, sockets.opened.size)
        assertEquals(ConnectionState.Disconnected, irc.state.value)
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

    private fun FakeWebSockets.Socket.refuse(code: Int) =
        listener.onFailure(this, IOException("Expected HTTP 101 response"), response(code))

    private fun FakeWebSockets.Socket.response(code: Int) =
        Response.Builder().request(request()).protocol(Protocol.HTTP_1_1).code(code).message("").build()

    private companion object {
        const val APP = "app"
        const val BUBBLE = "bubble"
        const val WIFI = 100L
        const val MOBILE = 200L
    }
}
