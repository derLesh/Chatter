package me.lesh.chatter.chat

import android.content.ContextWrapper
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.emotes.CheermoteRepository
import me.lesh.chatter.emotes.EmoteRepository
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.net.ChatterApi
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.ThirdPartyApi
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote
import me.lesh.chatter.testing.MemoryStore
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/** What the chat loads as the connection comes and goes. A guest stands in for a login: it reads the same way. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatRepositoryTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    /** The channels asked for at the recent-messages service, whether for their first load or a gap. */
    private val historyRequests = mutableListOf<String>()

    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher(RightHere()))
        .addInterceptor { chain ->
            val url = chain.request().url
            val isHistory = url.host == "recent-messages.robotty.de"
            if (isHistory) historyRequests += url.pathSegments.last()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("")
                .code(if (isHistory) 200 else 404)
                .body((if (isHistory) """{"messages":[]}""" else "").toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    /** Runs each request where it is made, so the test's clock covers it. */
    private class RightHere : AbstractExecutorService() {
        override fun execute(command: Runnable) = command.run()
        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private class FakeConnection : ChatConnection {
        override val messages = emptyFlow<IrcMessage>()
        override val state = MutableStateFlow(ConnectionState.Disconnected)
        override fun join(channel: String) = Unit
        override fun part(channel: String) = Unit
        override fun sendMessage(login: String, channel: String, text: String, replyParentId: String?) = false
    }

    private val notices = object : ChatNotices {
        override fun chatCleared() = ""
        override fun timeout(name: String, seconds: Int) = ""
        override fun ban(name: String) = ""
        override fun notConfirmed() = ""
        override fun messagesMissing() = ""
        override fun messagesMaybeMissing() = ""
    }

    private val stats = object : ChatStats {
        override fun countReceived(channel: String) = Unit
        override fun countMention(by: TalkedTo?) = Unit
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>) = Unit
    }

    private val connection = FakeConnection()
    private val context = ContextWrapper(null)
    private val helix = HelixApi(http) { null }
    private val thirdParty = ThirdPartyApi(http)
    private val auth = AuthRepository(MemoryStore(), http)
    private val emotes = EmoteRepository(helix, thirdParty)
    private val badges = BadgeRepository(helix, thirdParty, ChatterApi(http), supporterTitle = { "" }, contributorTitle = { "" })
    private val blocked = BlockedUsersRepository(helix, scope)
    private val chat = ChatRepository(
        context, connection, MessageBuilder(emotes, badges), emotes, badges, CheermoteRepository(helix),
        ChannelRepository(MemoryStore(preferencesOf(stringPreferencesKey("channels") to "forsen,xqc")), helix, scope),
        thirdParty, helix, auth, CommandExecutor(context, helix, auth, WhisperSender(context, helix, auth), blocked), notices,
        { _, _ -> null }, NoHoldNotices, ChatterRegistry(), blocked, stats,
        MutableStateFlow(emptyList()), MutableStateFlow(Settings()), emptyFlow(), scope, onWrote = { _, _ -> }, worker = dispatcher,
    )

    @Before
    fun start() = chat.start()

    @After
    fun stop() = scope.cancel()

    private fun connect() {
        connection.state.value = ConnectionState.Connecting
        scope.advanceUntilIdle()
        connection.state.value = ConnectionState.Connected
        scope.advanceUntilIdle()
    }

    /** As AppContainer does when somebody starts reading. */
    private fun logIn() {
        runBlocking { auth.continueAsGuest() }
        chat.resync()
        connect()
    }

    private fun logOut() {
        runBlocking { auth.leaveGuest() }
        connection.state.value = ConnectionState.Disconnected
        chat.reset()
        scope.advanceUntilIdle()
    }

    private fun historyRequestsDuring(what: () -> Unit): List<String> {
        historyRequests.clear()
        what()
        return historyRequests.sorted()
    }

    @Test
    fun loggingOutAndInAgainLoadsTheHistoryOnce() {
        assertEquals(listOf("forsen", "xqc"), historyRequestsDuring { logIn() })
        logOut()
        assertEquals(listOf("forsen", "xqc"), historyRequestsDuring { logIn() })
    }

    @Test
    fun theFirstConnectionAfterALogoutIsNoReconnect() {
        logIn()
        logOut()
        runBlocking { auth.continueAsGuest() }
        connection.state.value = ConnectionState.Connecting
        scope.advanceUntilIdle()
        assertEquals(ChatStatus.Connecting, chat.connectionStatus.value)
    }

    @Test
    fun aReconnectStillAsksForWhatWasMissed() {
        logIn()
        connection.state.value = ConnectionState.Connecting
        scope.advanceUntilIdle()
        assertEquals(ChatStatus.Reconnecting, chat.connectionStatus.value)
        assertEquals(listOf("forsen", "xqc"), historyRequestsDuring { connect() })
    }
}
