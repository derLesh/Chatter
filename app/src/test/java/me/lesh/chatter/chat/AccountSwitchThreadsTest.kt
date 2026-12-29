package me.lesh.chatter.chat

import android.content.ContextWrapper
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.Decrypted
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/**
 * Followed threads and unread mentions belong to the account they were made by: after a switch,
 * manual or because Twitch ended the active login, the next account starts without them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountSwitchThreadsTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    /** Twitch's answer per token to the validation; unknown tokens are refused. */
    private val validate = mutableMapOf<String, Int>()
    private val historyRequests = mutableListOf<String>()

    /** A token `<login>-<n>` belongs to the user `<login>`, whose id is `id-<login>`. */
    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher(RightHere()))
        .addInterceptor { chain ->
            val request = chain.request()
            val token = request.header("Authorization").orEmpty().substringAfter(' ')
            val (code, body) = when {
                request.url.host == "recent-messages.robotty.de" -> {
                    historyRequests += request.url.pathSegments.last()
                    200 to """{"messages":[]}"""
                }
                request.url.encodedPath == "/oauth2/validate" -> {
                    val name = token.substringBefore('-')
                    (validate[token] ?: 401) to
                        """{"login":"$name","user_id":"id-$name","client_id":"","scopes":[],"expires_in":0}"""
                }
                else -> 404 to ""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody("application/json".toMediaType())).build()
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
        override val confirmedJoins = MutableStateFlow(emptySet<String>())
        override val messages = MutableSharedFlow<IrcMessage>(extraBufferCapacity = 16)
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
        override fun chatNotOpened(channel: String) = ""
    }

    private val stats = object : ChatStats {
        override fun countReceived(channel: String) = Unit
        override fun countMention(by: TalkedTo?) = Unit
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>) = Unit
    }

    private val connection = FakeConnection()
    private val context = ContextWrapper(null)
    private val auth = AuthRepository(
        MemoryStore(),
        http,
        encrypt = { "enc:$it" },
        decrypt = { Decrypted.Plain(it.removePrefix("enc:")) },
        clearWebSession = {},
    )
    private val helix = HelixApi(http) { auth.freshToken() }.also { auth.helix = it }
    private val thirdParty = ThirdPartyApi(http)
    private val emotes = EmoteRepository(helix, thirdParty)
    private val badges = BadgeRepository(helix, thirdParty, ChatterApi(http), supporterTitle = { "" }, contributorTitle = { "" })
    private val blocked = BlockedUsersRepository(helix, scope)
    private val chat = ChatRepository(
        context, connection, MessageBuilder(emotes, badges), emotes, badges, CheermoteRepository(helix),
        ChannelRepository(MemoryStore(preferencesOf(stringPreferencesKey("channels") to "forsen")), helix, scope),
        thirdParty, helix, auth, CommandExecutor(context, helix, auth, WhisperSender(context, helix, auth), blocked), notices,
        { _, _ -> null }, NoHoldNotices, ChatterRegistry(), blocked, stats,
        MutableStateFlow(emptyList()), MutableStateFlow(Settings()), emptyFlow(), scope, onWrote = { _, _ -> }, worker = dispatcher,
    )

    /** The inbox's mentions as `<message id>@<owner>`. */
    private val inbox = mutableListOf<String>()

    @Before
    fun start() {
        chat.start()
        scope.launch { chat.inboxMentions.collect { inbox += "${it.item.id}@${it.owner}" } }
        runBlocking {
            auth.restore()
            logIn("leshbot-1")
            logIn("lesh-1")
        }
        accountChanged()
        connection.state.value = ConnectionState.Connected
        connection.confirmedJoins.value = setOf("forsen")
        scope.advanceUntilIdle()
    }

    @After
    fun stop() = scope.cancel()

    private suspend fun logIn(token: String) {
        validate[token] = 200
        auth.addToken(token).getOrThrow()
    }

    /** As AppContainer does when another account becomes the active one. */
    private fun accountChanged() {
        chat.resync()
        scope.advanceUntilIdle()
    }

    private fun receive(raw: String) {
        connection.messages.tryEmit(IrcMessage.parse(raw)!!)
        scope.advanceUntilIdle()
    }

    /** [from] answers [to] in the thread started by the message `root`. */
    private fun reply(from: String, to: String, id: String) = receive(
        "@id=$id;display-name=$from;reply-parent-msg-id=root;reply-parent-user-login=$to;" +
            "reply-thread-parent-msg-id=root :$from!$from@$from.tmi.twitch.tv PRIVMSG #forsen :@$to sure",
    )

    @Test
    fun theNextAccountDoesNotTakeOverTheThreadsOfThePrevious() {
        reply("someone", to = "lesh", id = "a")
        reply("other", to = "someone", id = "b")
        assertEquals(listOf("a@id-lesh", "b@id-lesh"), inbox)
        assertEquals(mapOf("forsen" to 2), chat.unreadMentions.value)

        runBlocking { auth.switchTo("id-leshbot") }
        accountChanged()
        assertEquals("the counts were the previous account's", emptyMap<String, Int>(), chat.unreadMentions.value)
        assertEquals(emptyMap<String, Long>(), chat.threads.followed.value)

        reply("other", to = "someone", id = "c")
        assertEquals(listOf("a@id-lesh", "b@id-lesh"), inbox)
        assertEquals(emptyMap<String, Int>(), chat.unreadMentions.value)
    }

    /** Twitch ended the active login, and the app went on with the other account by itself. */
    @Test
    fun aSwitchByTheAppItselfLeavesTheThreadsBehindBeforeTheChatCatchesUp() {
        reply("someone", to = "lesh", id = "a")
        validate["lesh-1"] = 401
        runBlocking { auth.refresh() }
        assertEquals("id-leshbot", auth.account?.userId)
        scope.advanceUntilIdle()

        // Before resync: what the connection brings next is read for the new account already.
        reply("other", to = "someone", id = "b")
        accountChanged()
        reply("other", to = "someone", id = "c")
        assertEquals(listOf("a@id-lesh"), inbox)
        assertEquals(emptyMap<String, Int>(), chat.unreadMentions.value)
    }

    @Test
    fun mentionsReadInTheirNotificationLeaveTheOtherNewMessagesUnread() {
        // The number of new messages goes out only while someone watches a chat.
        scope.launch { chat.messages("forsen").collect {} }
        reply("someone", to = "lesh", id = "a")
        receive("@id=b;display-name=other :other!other@other.tmi.twitch.tv PRIVMSG #forsen :hello")
        val unread = chat.unreadMessages.value
        assertTrue(unread.getValue("forsen") > 0)

        chat.clearUnreadMentions("forsen", account = "id-lesh")
        scope.advanceUntilIdle()
        assertEquals(emptyMap<String, Int>(), chat.unreadMentions.value)
        assertEquals(unread, chat.unreadMessages.value)
    }

    @Test
    fun aNotificationOfThePreviousAccountLeavesTheCountsOfThisOne() {
        reply("someone", to = "lesh", id = "a")
        chat.clearUnreadMentions("forsen", account = "id-leshbot")
        scope.advanceUntilIdle()
        assertEquals(mapOf("forsen" to 1), chat.unreadMentions.value)
    }

    @Test
    fun theNextAccountFollowsAThreadThePreviousOneUnfollowed() {
        reply("someone", to = "lesh", id = "a")
        chat.threads.unfollow("root")

        runBlocking { auth.switchTo("id-leshbot") }
        accountChanged()
        reply("someone", to = "leshbot", id = "b")
        reply("other", to = "someone", id = "c")
        assertEquals(listOf("a@id-lesh", "b@id-leshbot", "c@id-leshbot"), inbox)
        assertEquals(mapOf("forsen" to 2), chat.unreadMentions.value)
    }

    @Test
    fun aNewTokenForTheSameAccountKeepsItsThreadsAndCounts() {
        reply("someone", to = "lesh", id = "a")
        runBlocking { logIn("lesh-2") }
        scope.advanceUntilIdle()
        connection.confirmedJoins.value = emptySet()
        connection.state.value = ConnectionState.Connecting
        scope.advanceUntilIdle()
        historyRequests.clear()
        connection.state.value = ConnectionState.Connected
        connection.confirmedJoins.value = setOf("forsen")
        scope.advanceUntilIdle()

        reply("other", to = "someone", id = "b")
        assertEquals(listOf("a@id-lesh", "b@id-lesh"), inbox)
        assertEquals(mapOf("forsen" to 2), chat.unreadMentions.value)
        assertEquals("only the gap of the reconnect", listOf("forsen"), historyRequests)
    }

    @Test
    fun aSwitchLoadsNoHistory() {
        historyRequests.clear()
        runBlocking { auth.switchTo("id-leshbot") }
        accountChanged()
        assertEquals(emptyList<String>(), historyRequests)
    }
}
