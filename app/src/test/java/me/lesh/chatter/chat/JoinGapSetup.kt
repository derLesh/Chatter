package me.lesh.chatter.chat

import android.content.ContextWrapper
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.emotes.CheermoteRepository
import me.lesh.chatter.emotes.EmoteRepository
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.net.ChatterApi
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.ThirdPartyApi
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote
import me.lesh.chatter.testing.FakeKeystore
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.MemoryStore
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/**
 * The chat with the real connection, a Twitch that takes 20 JOINs in ten seconds, and a history
 * service, on the test's clock. c21 to c25 are joined ten seconds after the others. c1 is the
 * channel on screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
open class JoinGapSetup protected constructor() {
    /** @param receivedAt when the history service got it, which is what its answers go by. */
    protected class Said(val channel: String, val at: Long, val line: String, val receivedAt: Long = at)

    protected class Asked(val channel: String, val at: Long, val after: Long?, val status: Int)

    protected val names = (1..25).map { "c$it" }
    protected val dispatcher = StandardTestDispatcher()
    protected val scope = TestScope(dispatcher)

    /** All that was written, which the history service has whether Chatter was joined or not. */
    protected val said = mutableListOf<Said>()
    protected val asked = mutableListOf<Asked>()
    protected var serviceStatus = 200

    /** Channels Twitch never confirms, as where the user is banned. */
    protected val neverConfirmed = mutableSetOf<String>()
    protected var confirming = true
    protected val confirmed = mutableSetOf<String>()

    protected val requests = RightHere()

    /** How long the next message takes to the history service. */
    protected var receivedAfterMs: () -> Long = { 0L }

    /** Until when the history service had received messages as it looked them up. */
    protected var lookedUpAt = Long.MAX_VALUE

    protected val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher(requests))
        .addInterceptor { chain ->
            val url = chain.request().url
            val (code, body) = when {
                url.host == "recent-messages.robotty.de" -> serviceStatus to history(
                    url.pathSegments.last(),
                    url.queryParameter("after")?.toLong(),
                    url.queryParameter("limit")!!.toInt(),
                )
                url.encodedPath == "/oauth2/validate" ->
                    200 to if (chain.request().header("Authorization").orEmpty().endsWith(SECOND_TOKEN)) {
                        """{"login":"second","user_id":"10","scopes":[]}"""
                    } else {
                        """{"login":"me","user_id":"9","scopes":[]}"""
                    }
                else -> 404 to ""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("").code(code)
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
        .build()

    private fun history(channel: String, after: Long?, limit: Int): String {
        val at = minOf(lookedUpAt, phoneTime())
        asked += Asked(channel, at - START, after, serviceStatus)
        return said.filter { it.channel == channel && it.receivedAt > (after ?: 0L) && it.receivedAt <= at }
            .sortedBy { it.receivedAt }
            .takeLast(limit)
            .joinToString(",", """{"messages":[""", "]}") { "\"${it.line}\"" }
    }

    /** Runs each request where it is made, so the test's clock covers it. Those matching [hold] wait for [answer]. */
    protected inner class RightHere : AbstractExecutorService() {
        var hold: (Request) -> Boolean = { false }
        private val held = mutableListOf<Pair<Long, Runnable>>()
        private var answering = false

        /** Without [lookedUpWhenAsked] the service only looks the messages up now. */
        fun answer(lookedUpWhenAsked: Boolean = false) {
            val waiting = held.toList()
            held.clear()
            answering = lookedUpWhenAsked
            waiting.forEach { (askedAt, request) ->
                if (lookedUpWhenAsked) lookedUpAt = askedAt
                request.run()
            }
            if (lookedUpWhenAsked) lookedUpAt = Long.MAX_VALUE
            answering = false
        }

        override fun execute(command: Runnable) {
            // OkHttp hands its executor its own call type, which only tells its request by reflection.
            val request = runCatching { command.javaClass.getMethod("getRequest").invoke(command) as Request }.getOrNull()
            if (request != null && hold(request)) {
                held += phoneTime() to command
                return
            }
            // Can be the next in OkHttp's queue, started by the end of one in [answer].
            val before = lookedUpAt
            if (answering) lookedUpAt = Long.MAX_VALUE
            command.run()
            lookedUpAt = before
        }

        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    protected val notices = object : ChatNotices {
        override fun chatCleared() = ""
        override fun timeout(name: String, seconds: Int) = ""
        override fun ban(name: String) = ""
        override fun notConfirmed() = ""
        override fun messagesMissing() = "missing"
        override fun messagesMaybeMissing() = "maybe missing"
        override fun chatNotOpened(channel: String) = ""
    }

    protected val stats = object : ChatStats {
        override fun countReceived(channel: String) = Unit
        override fun countMention(by: TalkedTo?) = Unit
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>, at: Long) = Unit
    }

    protected val sockets = FakeWebSockets()
    protected val connection: IrcConnection =
        IrcConnection(sockets, scope, clock = { scope.currentTime + 1_000 }) { chat.priority(it) }
    protected val context = ContextWrapper(null)
    protected val helix = HelixApi(http) { "token" }
    protected val thirdParty = ThirdPartyApi(http)
    protected val auth: AuthRepository = AuthRepository(MemoryStore(), http).also { it.helix = helix }
    protected val emotes = EmoteRepository(helix, thirdParty)
    protected val badges = BadgeRepository(helix, thirdParty, ChatterApi(http), supporterTitle = { "" }, contributorTitle = { "" })
    protected val cheermotes = CheermoteRepository(helix)
    protected val blocked = BlockedUsersRepository(helix, scope)
    protected val channels = ChannelRepository(
        MemoryStore(
            preferencesOf(
                stringPreferencesKey("channels") to names.joinToString(","),
                stringPreferencesKey("channel_info") to
                    names.mapIndexed { i, name -> """{"login":"$name","id":"$i"}""" }.joinToString(",", "[", "]"),
            ),
        ),
        helix,
        scope,
    )
    protected val settings = MutableStateFlow(Settings())
    protected val rules = MutableStateFlow(emptyList<ChatRule>())
    protected val chat: ChatRepository = ChatRepository(
        context, connection, MessageBuilder(emotes, badges, cheers = cheermotes), emotes, badges, cheermotes, channels,
        thirdParty, helix, auth, CommandExecutor(context, helix, auth, WhisperSender(context, helix, auth), blocked), notices,
        { _, _ -> null }, NoHoldNotices, ChatterRegistry(), blocked, stats,
        rules, settings, emptyFlow(), scope, onWrote = { _, _ -> },
        onAnsweredElsewhere = { answered += it },
        now = ::phoneTime, worker = dispatcher, io = dispatcher,
    )

    protected val inboxChanges = mutableListOf<InboxChange>()
    protected val mentions = mutableListOf<String>()
    protected val notified = mutableListOf<String>()
    /** Channels whose mentions were answered on another device. */
    protected val answered = mutableListOf<String>()
    protected val gaps = mutableListOf<GapFilled>()

    protected fun phoneTime() = START + scope.currentTime

    @Before
    fun start() {
        FakeKeystore.install()
        chat.start()
        // As the app does at every login.
        scope.launch {
            auth.state.map { auth.account?.userId }.distinctUntilChanged().collectLatest { if (it != null) blocked.load(it) }
        }
        chat.windows.setVisible(this, visible = true, channels = setOf("c1"))
        scope.launch {
            chat.inboxChanges.collect {
                inboxChanges += it
                if (it is MentionEvent) mentions += it.item.id
            }
        }
        scope.launch { chat.mentionEvents.collect { notified += it.item.id } }
        scope.launch { chat.gapsFilled.collect { gaps += it } }
    }

    @After
    fun stop() = scope.cancel()

    /** As when the app opens: everything starts at once, and Twitch welcomes the login after 300 ms. */
    protected fun openApp() {
        runBlocking { auth.addToken("token").getOrThrow() }
        connection.setNetwork(1, validated = true)
        connection.connect("me", "token")
        chat.resync()
        pass(300)
        welcome()
    }

    protected fun welcome() = sockets.opened.last().receive(":tmi.twitch.tv 001 me :Welcome, GLHF!\r\n")

    /** The connection drops and is back after 20 seconds, in which [meanwhile] happens. */
    protected fun reconnect(meanwhile: () -> Unit = {}) {
        connection.setNetwork(null, validated = false)
        confirmed.clear()
        pass(10_000)
        meanwhile()
        pass(10_000)
        connection.setNetwork(2, validated = true)
        pass(300)
        welcome()
    }

    /** Time goes by; Twitch confirms each JOIN 100 ms after it was sent. After six silent minutes the connection counts as dead. */
    protected fun pass(ms: Long) = repeat((ms / 100).toInt()) { _ ->
        val socket = sockets.opened.lastOrNull()?.takeUnless { it.cancelled }
        val sent = LinkedHashSet<String>()
        socket?.sent.orEmpty().forEach { line ->
            val named = line.substringAfter(' ').split(",").map { it.drop(1) }
            if (line.startsWith("JOIN ")) sent += named
            if (line.startsWith("PART ")) sent -= named.toSet()
        }
        scope.advanceTimeBy(100)
        scope.runCurrent()
        if (confirming) sent.filter { it !in neverConfirmed && confirmed.add(it) }.forEach {
            socket?.receive("@emote-only=0;room-id=${names.indexOf(it)};slow=0 :tmi.twitch.tv ROOMSTATE #$it\r\n")
        }
        scope.runCurrent()
    }

    /** Somebody writes [id] in [channel]; Chatter only hears it once joined. */
    protected fun say(channel: String, id: String, text: String = id) =
        transmit(channel, "@id=$id;tmi-sent-ts=${phoneTime()};user-id=5 :a!a@a PRIVMSG #$channel :$text")

    protected fun delete(channel: String, id: String) = transmit(channel, "@target-msg-id=$id;login=a :tmi.twitch.tv CLEARMSG #$channel :$id")

    protected fun transmit(channel: String, line: String) {
        said += Said(channel, phoneTime(), line, receivedAt = phoneTime() + receivedAfterMs())
        if (channel in confirmed) sockets.opened.last().receive(line + "\r\n")
    }

    protected fun items(channel: String): List<ChatItem> {
        var found = emptyList<ChatItem>()
        scope.launch { found = chat.messagesFrom(channel, "a", limit = 1_000) }
        scope.runCurrent()
        return found
    }

    protected fun shown(channel: String) = items(channel).map { it.id }

    protected fun askedFor(channel: String) = asked.filter { it.channel == channel }

    /** Chatter's own lines, such as that messages are missing. */
    protected fun noticesIn(channel: String): List<String> = rowsIn(channel).filter { it.kind == MessageKind.Notice }.map { it.text }

    protected fun rowsIn(channel: String): List<ChatItem> {
        val watcher = scope.launch { chat.messages(channel).collect {} }
        pass(200)
        watcher.cancel()
        return chat.messages(channel).value
    }

    protected companion object {
        /** The phone's time of day when a test starts. */
        const val START = 1_000_000_000L

        /** Logs in the account `second` instead of `me`. */
        const val SECOND_TOKEN = "token-of-second"
    }
}
