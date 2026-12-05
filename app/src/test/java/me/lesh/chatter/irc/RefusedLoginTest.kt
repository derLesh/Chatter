package me.lesh.chatter.irc

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RefusedLoginTest {
    private val state = MutableStateFlow(ConnectionState.Connected)
    private val connectedAt = mutableListOf<Long>()
    private var loginWorks = true

    private fun TestScope.watch(chatAnswers: ConnectionState) = backgroundScope.launch {
        RefusedLogin(
            state,
            renewLogin = { loginWorks },
            connect = {
                connectedAt += currentTime
                state.value = chatAnswers
            },
        ).watch()
    }

    @Test
    fun aRefusedLoginThatStillWorksConnectsAgain() = runTest {
        watch(chatAnswers = ConnectionState.Connected)
        runCurrent()
        assertEquals(emptyList<Long>(), connectedAt)

        state.value = ConnectionState.AuthFailed
        advanceTimeBy(60_000)
        assertEquals(listOf(0L), connectedAt)
        assertEquals(ConnectionState.Connected, state.value)
    }

    @Test
    fun refusedAgainAndAgainItWaitsLongerEachTime() = runTest {
        watch(chatAnswers = ConnectionState.AuthFailed)
        state.value = ConnectionState.AuthFailed
        advanceTimeBy(40_000)
        assertEquals(listOf(0L, 5_000L, 15_000L, 35_000L), connectedAt)

        advanceTimeBy(3_600_000)
        assertEquals(RefusedLogin.LONGEST_WAIT_MS, connectedAt.last() - connectedAt[connectedAt.size - 2])
    }

    /** Refused while the next answer is still awaited, the state looks the same before and after. */
    @Test
    fun aRefusalAfterASlowConnectionIsSeen() = runTest {
        watch(chatAnswers = ConnectionState.Connecting)
        state.value = ConnectionState.AuthFailed
        advanceTimeBy(20_000)
        assertEquals(listOf(0L), connectedAt)

        state.value = ConnectionState.AuthFailed
        runCurrent()
        assertEquals(listOf(0L, 20_000L), connectedAt)
    }

    @Test
    fun aLoginThatIsOverDoesNotConnect() = runTest {
        loginWorks = false
        watch(chatAnswers = ConnectionState.Connected)
        state.value = ConnectionState.AuthFailed
        runCurrent()
        // Logged out, or the next account connected by itself.
        state.value = ConnectionState.Disconnected
        advanceTimeBy(60_000)
        assertEquals(emptyList<Long>(), connectedAt)
    }
}
