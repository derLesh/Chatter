package me.lesh.chatter.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.pass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A phone in deep sleep: real time runs on, waits in the app stand still, and only an alarm or a message wakes it. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionAlarmTest {
    private val sockets = FakeWebSockets()
    private var asleep = 0L
    private var ringsAt: Long? = null
    private var rings = 0

    private val TestScope.realTime get() = testScheduler.currentTime + 1_000 + asleep

    private lateinit var irc: IrcConnection
    private lateinit var alarm: ConnectionAlarm
    private lateinit var service: Job

    private fun TestScope.start() {
        irc = IrcConnection(sockets, backgroundScope, clock = { realTime })
        alarm = ConnectionAlarm(irc.state, irc.pings, irc::checkOverdue) { wait -> ringsAt = wait?.let { realTime + it } }
        service = backgroundScope.launch { alarm.keepAhead() }
        runCurrent()
    }

    private fun TestScope.connect() {
        irc.connectAnonymously()
        sockets.opened.last().welcomes()
        runCurrent()
    }

    private fun FakeWebSockets.Socket.welcomes() = receive(":tmi.twitch.tv 001 justinfan :Welcome, GLHF!\r\n")

    /** Sleeps for [millis] of real time, waking up only for the alarm, and then as long as it asks for. */
    private fun TestScope.sleep(millis: Long, afterRing: () -> Unit = {}) {
        val until = realTime + millis
        while (true) {
            val next = ringsAt?.takeIf { it <= until } ?: break
            asleep += (next - realTime).coerceAtLeast(0)
            ringsAt = null
            rings++
            val work = backgroundScope.launch { alarm.rang() }
            runCurrent()
            afterRing()
            while (work.isActive) pass(1_000)
        }
        asleep += (until - realTime).coerceAtLeast(0)
    }

    @Test
    fun aHealthyNightNeverRings() = runTest {
        start()
        connect()
        repeat(8 * 12) {
            sleep(5 * 60_000)
            sockets.opened.last().receive("PING :tmi.twitch.tv\r\n")
            runCurrent()
        }
        assertEquals(0, rings)
        assertEquals(1, sockets.opened.size)
    }

    @Test
    fun aConnectionThatDiesAsleepIsBackAfterTheFirstRing() = runTest {
        start()
        connect()
        sleep(5 * 60_000)
        sockets.opened.last().receive("PING :tmi.twitch.tv\r\n")
        runCurrent()
        // The last sign of life comes right before the next PING would have.
        sleep(5 * 60_000 - 1)
        sockets.opened.last().receive(":a!a@a PRIVMSG #c :hi\r\n")
        sleep(8 * 60_000) { sockets.opened.last().welcomes() }
        assertEquals(1, rings)
        assertEquals(2, sockets.opened.size)
        assertEquals(ConnectionState.Connected, irc.state.value)
    }

    @Test
    fun whileTwitchStaysAwayItTriesFiveTimesAnHourAtMost() = runTest {
        start()
        connect()
        sleep(60 * 60_000) { assertEquals("once per ring", rings + 1, sockets.opened.size) }
        assertTrue("$rings rings", rings in 4..5)
        assertEquals(ConnectionState.Connecting, irc.state.value)
        sleep(12 * 60_000) { sockets.opened.last().welcomes() }
        assertEquals(ConnectionState.Connected, irc.state.value)
    }

    @Test
    fun withoutANetworkNothingRings() = runTest {
        start()
        irc.setNetwork(1, validated = true)
        connect()
        irc.setNetwork(null, validated = false)
        runCurrent()
        assertNull(ringsAt)
        irc.setNetwork(1, validated = true)
        runCurrent()
        assertEquals(realTime + ConnectionAlarm.WAIT_MS, ringsAt)
    }

    @Test
    fun aClosedConnectionOrServiceTakesTheAlarmAlong() = runTest {
        start()
        assertNull("nothing is connected yet", ringsAt)
        connect()
        irc.disconnect()
        runCurrent()
        assertNull(ringsAt)
        connect()
        service.cancel()
        runCurrent()
        assertNull(ringsAt)
    }

    @Test
    fun theAlarmRingingLateAfterADisconnectDoesNothing() = runTest {
        start()
        connect()
        irc.disconnect()
        runCurrent()
        val work = backgroundScope.launch { alarm.rang() }
        runCurrent()
        assertFalse(work.isActive)
        assertNull(ringsAt)
        assertEquals(1, sockets.opened.size)
    }
}
