package me.lesh.chatter.irc

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A message sent while the chat reconnects waits for it, but not for a connection nothing brings back. */
@OptIn(ExperimentalCoroutinesApi::class)
class AwaitConnectedTest {
    @Test
    fun aConnectionThatIsUpNeedsNoWait() = runTest {
        assertTrue(MutableStateFlow(ConnectionState.Connected).awaitConnected(WAIT_MS))
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun aMessageWaitsForTheConnectionToComeBack() = runTest {
        val state = MutableStateFlow(ConnectionState.WaitingForNetwork)
        val waiting = async { state.awaitConnected(WAIT_MS) }
        advanceTimeBy(3_000)
        state.value = ConnectionState.Connecting
        advanceTimeBy(1_000)
        assertFalse(waiting.isCompleted)
        state.value = ConnectionState.Connected
        runCurrent()
        assertTrue(waiting.await())
        assertEquals(4_000L, testScheduler.currentTime)
    }

    @Test
    fun aConnectionThatTakesTooLongIsGivenUpOn() = runTest {
        val state = MutableStateFlow(ConnectionState.Connecting)
        assertFalse(state.awaitConnected(WAIT_MS))
        assertEquals(WAIT_MS, testScheduler.currentTime)
    }

    @Test
    fun aClosedConnectionOrARefusedLoginIsNotWaitedFor() = runTest {
        assertFalse(MutableStateFlow(ConnectionState.Disconnected).awaitConnected(WAIT_MS))
        assertFalse(MutableStateFlow(ConnectionState.AuthFailed).awaitConnected(WAIT_MS))
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun aRefusedLoginWhileWaitingEndsTheWait() = runTest {
        val state = MutableStateFlow(ConnectionState.Connecting)
        val waiting = async { state.awaitConnected(WAIT_MS) }
        advanceTimeBy(2_000)
        state.value = ConnectionState.AuthFailed
        runCurrent()
        assertFalse(waiting.await())
        assertEquals(2_000L, testScheduler.currentTime)
    }

    private companion object {
        const val WAIT_MS = 15_000L
    }
}
