package me.lesh.chatter.chat

import android.content.ContextWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.emotes.CheermoteRepository
import me.lesh.chatter.emotes.EmoteRepository
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.net.ChatterApi
import me.lesh.chatter.net.NotLoggedInException
import me.lesh.chatter.net.ThirdPartyApi
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.MemoryStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is written as one account never goes out as another, whenever the user switches. */
class SendAsAccountTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sockets = FakeWebSockets()
    private val twitch = FakeTwitchLogin()
    private val irc = IrcConnection(sockets, scope, clock = { System.nanoTime() / 1_000_000 })
    private val chat = repository()

    @After
    fun stop() = scope.cancel()

    private fun repository(): ChatRepository {
        val context = ContextWrapper(null)
        val (http, helix, auth) = Triple(twitch.http, twitch.helix, twitch.auth)
        val thirdParty = ThirdPartyApi(http)
        val emotes = EmoteRepository(helix, thirdParty)
        val badges = BadgeRepository(helix, thirdParty, ChatterApi(http), supporterTitle = { "" }, contributorTitle = { "" })
        val chatters = ChatterRegistry()
        val blocked = BlockedUsersRepository(helix, scope)
        return ChatRepository(
            context, irc, MessageBuilder(emotes, badges, chatters), emotes, badges, CheermoteRepository(helix),
            ChannelRepository(MemoryStore(), helix, scope), thirdParty, helix, auth,
            CommandExecutor(context, helix, auth, WhisperSender(context, helix, auth), blocked), NoNotices,
            { _, _ -> null }, NoHoldNotices, chatters, blocked, NoStats,
            MutableStateFlow(emptyList()), MutableStateFlow(Settings()), emptyFlow(), scope,
            onWrote = { _, _ -> },
        )
    }

    private fun connectAs(userId: String): FakeWebSockets.Socket {
        irc.connect(twitch.login(userId), twitch.token(userId))
        return sockets.opened.last().also { it.receive(":tmi.twitch.tv 001 ${twitch.login(userId)} :Welcome, GLHF!\r\n") }
    }

    private fun FakeWebSockets.Socket.messages() = sent.filter { "PRIVMSG" in it }.map { it.substringAfter(" :") }

    @Test
    fun aMessageStillWaitingWhenTheAccountIsSwitchedStaysUnsent() = runBlocking {
        twitch.logIn("2")
        twitch.logIn("1")
        val first = connectAs("1")
        assertEquals(SendResult.Ok, chat.send("forsen", "first", replyTo = null, account = "1"))

        // The channel takes one message a second, so this one waits.
        val waiting = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { chat.send("forsen", "second", replyTo = null, account = "1") }
        delay(200)
        assertFalse("it should still wait", waiting.isCompleted)
        twitch.auth.switchTo("2")
        val second = connectAs("2")

        assertEquals(SendResult.NotConnected, waiting.await())
        assertEquals(listOf("first"), first.messages())
        assertEquals(emptyList<String>(), second.messages())
    }

    @Test
    fun aMessageOfAnotherAccountIsNotSent() = runBlocking {
        twitch.logIn("2")
        val socket = connectAs("2")
        assertEquals(SendResult.NotConnected, chat.send("forsen", "hello", replyTo = null, account = "1"))
        assertEquals(SendResult.NotConnected, chat.send("forsen", "/ban someone", replyTo = null, account = "1"))
        assertEquals(emptyList<String>(), socket.messages())
        assertTrue(twitch.requests.none { it.method == "POST" })
    }

    /** The login switches first and the connection follows. */
    @Test
    fun aMessageIsNotSentOverThePreviousAccountsConnection() = runBlocking {
        twitch.logIn("1")
        val socket = connectAs("1")
        twitch.logIn("2")
        assertEquals(SendResult.NotConnected, chat.send("forsen", "hello", replyTo = null, account = "2"))
        assertEquals(emptyList<String>(), socket.messages())
    }

    /** A command first asks Twitch for the id of the user it names, e.g. `/mod someone`. */
    @Test
    fun aCommandIsNotRunByTheNextAccount() = runBlocking {
        lateinit var twitch: FakeTwitchLogin
        twitch = FakeTwitchLogin { request ->
            if (request.url.queryParameter("login") != "someone") return@FakeTwitchLogin null
            runBlocking { twitch.auth.switchTo("2") }
            """{"data":[{"id":"9","login":"someone","display_name":"someone"}]}"""
        }
        twitch.logIn("2")
        twitch.logIn("1")
        val helix = twitch.helix.onlyWhile { twitch.auth.account?.userId == "1" }

        val target = helix.users(listOf("someone")).single().id
        val refused = runCatching { helix.setModerator(channelId = "5", userId = target, add = true) }.exceptionOrNull()

        assertTrue("$refused", refused is NotLoggedInException)
        assertTrue(twitch.requests.none { it.url.encodedPath.startsWith("/helix/moderation") })
    }

    private object NoNotices : ChatNotices {
        override fun chatCleared() = ""
        override fun timeout(name: String, seconds: Int) = ""
        override fun ban(name: String) = ""
        override fun notConfirmed() = ""
        override fun messagesMissing() = ""
        override fun messagesMaybeMissing() = ""
        override fun chatNotOpened(channel: String) = ""
    }

    private object NoStats : ChatStats {
        override fun countReceived(channel: String) = Unit
        override fun countMention(by: TalkedTo?) = Unit
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>, at: Long) = Unit
    }
}
