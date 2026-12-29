package me.lesh.chatter.irc

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.testing.FakeWebSockets
import okhttp3.Protocol
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * The user closing the chat connection, and what may open it again while the process lives on: a
 * real [IrcConnection] on sockets that go nowhere, driven by the login the way the app drives it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatConnectorTest {
    private val sockets = FakeWebSockets()
    private val auth = MutableStateFlow<AuthState>(AuthState.Loading)

    private fun account(login: String = "viewer", userId: String = "1", token: String = "first") =
        AuthState.LoggedIn(Account(login, userId, token, refreshToken = "refresh", expiresAt = 0))

    private fun TestScope.started(): Pair<IrcConnection, ChatConnector> {
        val irc = IrcConnection(sockets, backgroundScope, clock = { testScheduler.currentTime + 1_000 })
        val connector = ChatConnector(irc, auth)
        // One collector, like the app's: the login states arrive in order.
        backgroundScope.launch { auth.collect(connector::follow) }
        runCurrent()
        return irc to connector
    }

    private fun FakeWebSockets.Socket.welcome() = receive(":tmi.twitch.tv 001 viewer :Welcome, GLHF!\r\n")

    /** The login it sends once the socket is open. */
    private fun FakeWebSockets.Socket.password(): String? {
        if (sent.isEmpty()) {
            listener.onOpen(this, Response.Builder().request(request()).protocol(Protocol.HTTP_1_1).code(101).message("").build())
        }
        return sent.firstOrNull { it.startsWith("PASS ") }
    }

    private fun TestScope.pass(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun theFirstLoginConnects() = runTest {
        val (irc, connector) = started()
        connector.connect() // the app asks before the stored login is read
        assertEquals(0, sockets.opened.size)

        auth.value = account()
        runCurrent()
        sockets.opened.single().welcome()
        assertEquals(ConnectionState.Connected, irc.state.value)
        assertEquals("PASS oauth:first", sockets.opened.single().password())
    }

    @Test
    fun aRenewedTokenAfterTheUserClosedItStaysClosed() = runTest {
        auth.value = account()
        val (irc, connector) = started()
        sockets.opened.single().welcome()

        connector.closeByUser()
        assertEquals(ConnectionState.Disconnected, irc.state.value)
        auth.value = account(token = "renewed")
        pass(60 * 60_000)

        assertEquals(1, sockets.opened.size)
        assertEquals(ConnectionState.Disconnected, irc.state.value)
    }

    @Test
    fun anotherAccountTakingOverAfterTheUserClosedItStaysClosed() = runTest {
        auth.value = account()
        val (irc, connector) = started()
        sockets.opened.single().welcome()

        connector.closeByUser()
        auth.value = account(login = "other", userId = "2", token = "theirs")
        pass(60 * 60_000)

        assertEquals(1, sockets.opened.size)
        assertEquals(ConnectionState.Disconnected, irc.state.value)
    }

    @Test
    fun aRefusedLoginOrTheServiceStartingAfterTheUserClosedItStaysClosed() = runTest {
        auth.value = account()
        val (irc, connector) = started()
        connector.closeByUser()

        connector.connectUnlessClosedByUser()
        pass(60_000)

        assertEquals(1, sockets.opened.size)
        assertEquals(ConnectionState.Disconnected, irc.state.value)
    }

    @Test
    fun openingTheAppAgainConnectsWithTheNewestToken() = runTest {
        auth.value = account()
        val (irc, connector) = started()
        sockets.opened.single().welcome()
        connector.closeByUser()
        auth.value = account(token = "renewed")
        runCurrent()

        connector.connect()
        val reopened = sockets.opened.last()
        assertEquals(2, sockets.opened.size)
        assertEquals("PASS oauth:renewed", reopened.password())
        reopened.welcome()
        assertEquals(ConnectionState.Connected, irc.state.value)

        // Open again, so the next renewal is handed over like before.
        auth.value = account(token = "third")
        runCurrent()
        reopened.listener.onFailure(reopened, IOException("gone"), null)
        pass(3_000)
        assertEquals("PASS oauth:third", sockets.opened.last().password())
    }

    @Test
    fun aRenewedTokenIsUsedOnTheNextReconnect() = runTest {
        auth.value = account()
        val (irc, _) = started()
        val first = sockets.opened.single()
        first.welcome()

        auth.value = account(token = "renewed")
        runCurrent()
        assertEquals("the running session stays", 1, sockets.opened.size)
        assertEquals(ConnectionState.Connected, irc.state.value)

        first.listener.onFailure(first, IOException("gone"), null)
        pass(3_000)
        assertEquals(2, sockets.opened.size)
        assertEquals("PASS oauth:renewed", sockets.opened.last().password())
    }

    @Test
    fun aDisconnectWithoutTheUserLetsTheNextLoginConnect() = runTest {
        auth.value = account()
        val (irc, connector) = started()
        sockets.opened.single().welcome()

        // Logging out closes the connection; whoever logs in next reads again.
        connector.disconnect()
        auth.value = AuthState.LoggedOut
        runCurrent()
        auth.value = account(login = "other", userId = "2", token = "theirs")
        runCurrent()

        assertEquals(2, sockets.opened.size)
        assertEquals("PASS oauth:theirs", sockets.opened.last().password())
        sockets.opened.last().welcome()
        assertEquals(ConnectionState.Connected, irc.state.value)
    }

    @Test
    fun aQuickLogoutAndLoginEndsConnectedAsTheNewAccount() = runTest {
        auth.value = account()
        val (irc, _) = started()
        sockets.opened.single().welcome()

        auth.value = AuthState.LoggedOut
        auth.value = account(login = "other", userId = "2", token = "theirs")
        runCurrent()
        auth.value = AuthState.LoggedOut
        runCurrent()
        auth.value = account(login = "third", userId = "3", token = "newest")
        runCurrent()

        val last = sockets.opened.last()
        assertEquals("PASS oauth:newest", last.password())
        last.welcome()
        assertEquals(ConnectionState.Connected, irc.state.value)
        assertTrue(sockets.opened.dropLast(1).all { it.cancelled || it.closed })
    }

    @Test
    fun aGuestFollowsTheSameRules() = runTest {
        auth.value = AuthState.Guest
        val (irc, connector) = started()
        sockets.opened.single().welcome()

        connector.closeByUser()
        auth.value = account()
        pass(60_000)
        assertEquals(1, sockets.opened.size)

        connector.connect()
        assertEquals(2, sockets.opened.size)
        assertEquals("PASS oauth:first", sockets.opened.last().password())
        assertEquals(ConnectionState.Connecting, irc.state.value)
    }

    /** Without channels nobody reads; a renewal every few hours would open the chat for nothing. */
    @Test
    fun aRenewedTokenOpensNothingThatWasClosedForWantOfChannels() = runTest {
        auth.value = account()
        val (irc, connector) = started()
        connector.disconnect()
        auth.value = account(token = "renewed")
        pass(60_000)
        assertEquals(1, sockets.opened.size)

        auth.value = AuthState.LoggedOut
        runCurrent()
        auth.value = account(token = "again")
        runCurrent()
        assertEquals("a login does", 2, sockets.opened.size)
        assertEquals(ConnectionState.Connecting, irc.state.value)
    }
}
