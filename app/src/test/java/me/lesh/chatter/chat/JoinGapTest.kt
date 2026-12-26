package me.lesh.chatter.chat

import android.content.ContextWrapper
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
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
import me.lesh.chatter.channels.RemovedPage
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/**
 * Messages written between asking for a channel's history and Twitch confirming its JOIN, with the
 * real connection. Twitch takes 20 JOINs in ten seconds, so c21 to c25 are joined ten seconds after
 * the others. c1 is the channel on screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class JoinGapTest {
    private class Said(val channel: String, val at: Long, val line: String)

    private class Asked(val channel: String, val at: Long, val after: Long?)

    private val names = (1..25).map { "c$it" }
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    /** All that was written, which the history service has whether Chatter was joined or not. */
    private val said = mutableListOf<Said>()
    private val asked = mutableListOf<Asked>()
    private var serviceStatus = 200

    /** Channels Twitch never confirms, as where the user is banned. */
    private val neverConfirmed = mutableSetOf<String>()
    private var confirming = true
    private val confirmed = mutableSetOf<String>()

    private val requests = RightHere()

    /** Until when the history service had received messages as it looked them up. */
    private var lookedUpAt = Long.MAX_VALUE

    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher(requests))
        .addInterceptor { chain ->
            val url = chain.request().url
            val (code, body) = when {
                url.host == "recent-messages.robotty.de" -> serviceStatus to history(url.pathSegments.last(), url.queryParameter("after")?.toLong())
                url.encodedPath == "/oauth2/validate" -> 200 to """{"login":"me","user_id":"9","scopes":[]}"""
                else -> 404 to ""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("").code(code)
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
        .build()

    private fun history(channel: String, after: Long?): String {
        asked += Asked(channel, scope.currentTime, after)
        return said.filter { it.channel == channel && it.at > (after ?: 0L) && it.at <= lookedUpAt }
            .joinToString(",", """{"messages":[""", "]}") { "\"${it.line}\"" }
    }

    /** Runs each request where it is made, so the test's clock covers it. Those matching [hold] wait for [answer]. */
    private class RightHere : AbstractExecutorService() {
        var hold: (Request) -> Boolean = { false }
        private val held = mutableListOf<Runnable>()

        fun answer() {
            val waiting = held.toList()
            held.clear()
            waiting.forEach(Runnable::run)
        }

        override fun execute(command: Runnable) {
            // OkHttp hands its executor its own call type, which only tells its request by reflection.
            val request = runCatching { command.javaClass.getMethod("getRequest").invoke(command) as Request }.getOrNull()
            if (request != null && hold(request)) held += command else command.run()
        }

        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private val notices = object : ChatNotices {
        override fun chatCleared() = ""
        override fun timeout(name: String, seconds: Int) = ""
        override fun ban(name: String) = ""
        override fun notConfirmed() = ""
        override fun messagesMissing() = "missing"
        override fun messagesMaybeMissing() = "maybe missing"
    }

    private val stats = object : ChatStats {
        override fun countReceived(channel: String) = Unit
        override fun countMention(by: TalkedTo?) = Unit
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>) = Unit
    }

    private val sockets = FakeWebSockets()
    private val connection: IrcConnection =
        IrcConnection(sockets, scope, clock = { scope.currentTime + 1_000 }) { chat.priority(it) }
    private val context = ContextWrapper(null)
    private val helix = HelixApi(http) { "token" }
    private val thirdParty = ThirdPartyApi(http)
    private val auth: AuthRepository = AuthRepository(MemoryStore(), http).also { it.helix = helix }
    private val emotes = EmoteRepository(helix, thirdParty)
    private val badges = BadgeRepository(helix, thirdParty, ChatterApi(http), supporterTitle = { "" }, contributorTitle = { "" })
    private val cheermotes = CheermoteRepository(helix)
    private val blocked = BlockedUsersRepository(helix, scope)
    private val channels = ChannelRepository(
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
    private val settings = MutableStateFlow(Settings())
    private val chat: ChatRepository = ChatRepository(
        context, connection, MessageBuilder(emotes, badges, cheers = cheermotes), emotes, badges, cheermotes, channels,
        thirdParty, helix, auth, CommandExecutor(context, helix, auth, WhisperSender(context, helix, auth), blocked), notices,
        { _, _ -> null }, NoHoldNotices, ChatterRegistry(), blocked, stats,
        MutableStateFlow(emptyList()), settings, emptyFlow(), scope, onWrote = { _, _ -> },
        now = ::phoneTime, worker = dispatcher, io = dispatcher,
    )

    private val mentions = mutableListOf<String>()
    private val notified = mutableListOf<String>()
    private val gaps = mutableListOf<GapFilled>()

    private fun phoneTime() = 1_000_000_000 + scope.currentTime

    @Before
    fun start() {
        FakeKeystore.install()
        chat.start()
        chat.windows.setVisible(this, visible = true, channels = setOf("c1"))
        scope.launch { chat.inboxMentions.collect { mentions += it.item.id } }
        scope.launch { chat.mentionEvents.collect { notified += it.item.id } }
        scope.launch { chat.gapsFilled.collect { gaps += it } }
    }

    @After
    fun stop() = scope.cancel()

    /** As when the app opens: everything starts at once, and Twitch welcomes the login after 300 ms. */
    private fun openApp() {
        runBlocking { auth.addToken("token").getOrThrow() }
        connection.setNetwork(1, validated = true)
        connection.connect("me", "token")
        chat.resync()
        pass(300)
        welcome()
    }

    private fun welcome() = sockets.opened.last().receive(":tmi.twitch.tv 001 me :Welcome, GLHF!\r\n")

    /** The connection drops and is back after 20 seconds, in which [meanwhile] happens. */
    private fun reconnect(meanwhile: () -> Unit = {}) {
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
    private fun pass(ms: Long) = repeat((ms / 100).toInt()) { _ ->
        val socket = sockets.opened.lastOrNull()?.takeUnless { it.cancelled }
        val sent = socket?.sent.orEmpty().filter { it.startsWith("JOIN ") }
            .flatMap { it.removePrefix("JOIN ").split(",") }.map { it.drop(1) }
        scope.advanceTimeBy(100)
        scope.runCurrent()
        if (confirming) sent.filter { it !in neverConfirmed && confirmed.add(it) }.forEach {
            socket?.receive("@emote-only=0;room-id=${names.indexOf(it)};slow=0 :tmi.twitch.tv ROOMSTATE #$it\r\n")
        }
        scope.runCurrent()
    }

    /** Somebody writes [id] in [channel]; Chatter only hears it once joined. */
    private fun say(channel: String, id: String, text: String = id) =
        transmit(channel, "@id=$id;tmi-sent-ts=${phoneTime()};user-id=5 :a!a@a PRIVMSG #$channel :$text")

    private fun delete(channel: String, id: String) = transmit(channel, "@target-msg-id=$id;login=a :tmi.twitch.tv CLEARMSG #$channel :$id")

    private fun transmit(channel: String, line: String) {
        said += Said(channel, phoneTime(), line)
        if (channel in confirmed) sockets.opened.last().receive(line + "\r\n")
    }

    private fun items(channel: String): List<ChatItem> {
        var found = emptyList<ChatItem>()
        scope.launch { found = chat.messagesFrom(channel, "a", limit = 1_000) }
        scope.runCurrent()
        return found
    }

    private fun shown(channel: String) = items(channel).map { it.id }

    /** Chatter's own lines, such as that messages are missing. */
    private fun noticesIn(channel: String): List<String> {
        val watcher = scope.launch { chat.messages(channel).collect {} }
        pass(200)
        watcher.cancel()
        return chat.messages(channel).value.filter { it.kind == MessageKind.Notice }.map { it.text }
    }

    private fun askedFor(channel: String) = asked.filter { it.channel == channel }

    @Test
    fun theChannelOnScreenShowsItsHistoryAtOnceAndTheRestAfterItsJoin() {
        say("c1", "before")
        pass(10_000)
        openApp()
        assertEquals("not later than without a gap to fill", listOf("before"), shown("c1"))
        say("c1", "between")
        pass(200)
        say("c1", "live")
        pass(2_000)

        assertEquals(listOf("before", "between", "live"), shown("c1"))
        val (first, second) = askedFor("c1")
        assertEquals("the first at once", listOf(10_000L, null), listOf(first.at, first.after))
        assertEquals("the second only from the newest message on", 1_000_000_000L - 5_000, second.after)
        assertEquals("no unread line at every start", emptyList<GapFilled>(), gaps)
        pass(300_000)
        assertEquals(2, askedFor("c1").size)
    }

    @Test
    fun otherChannelsAreAskedForOnceAfterTheirJoin() {
        names.forEach { say(it, "before-$it") }
        openApp()
        pass(5_000)
        names.forEach { say(it, "between-$it") }
        assertEquals("nobody asks for them before", emptyList<Asked>(), askedFor("c25"))
        pass(10_000)
        names.forEach { say(it, "live-$it") }
        pass(1_000)

        names.forEach { assertEquals(listOf("before-$it", "between-$it", "live-$it"), shown(it)) }
        assertEquals("only the channel on screen twice", (names + "c1").sorted(), asked.map { it.channel }.sorted())
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun aChannelOpenedBeforeItsJoinIsAskedForAtOnceAndAgainAfterIt() {
        say("c25", "before")
        openApp()
        pass(3_000)
        chat.windows.setChannels(this, setOf("c25"))
        scope.runCurrent()
        assertEquals(listOf("before"), shown("c25"))
        say("c25", "between")
        pass(12_000)
        assertEquals(listOf("before", "between"), shown("c25"))
        assertEquals(2, askedFor("c25").size)
    }

    /** The app opens it only after looking up its name and picture. */
    @Test
    fun aChannelJustAddedIsAskedForBeforeItIsOnScreen() {
        openApp()
        pass(20_000)
        lateinit var removed: RemovedPage
        scope.launch { removed = channels.remove("c25")!! }
        pass(1_000)
        confirmed -= "c25"
        asked.clear()
        say("c25", "before")
        scope.launch { channels.putBack(removed) }
        scope.runCurrent()
        assertEquals(listOf(scope.currentTime), askedFor("c25").map { it.at })
        say("c25", "between")
        pass(1_000)
        assertEquals(listOf("before", "between"), shown("c25"))
        assertEquals(2, askedFor("c25").size)
    }

    @Test
    fun aChannelOpenedWhileItsEmotesLoadIsAskedForAtOnce() {
        requests.hold = { it.url.host == "api.betterttv.net" }
        openApp()
        // The channel on screen has the first three seconds to itself.
        pass(4_000)
        val openedAt = scope.currentTime
        chat.windows.setChannels(this, setOf("c25"))
        scope.runCurrent()
        assertEquals(listOf(openedAt), askedFor("c25").map { it.at })
    }

    @Test
    fun aReconnectAsksOncePerChannelAndMissesNothing() {
        openApp()
        pass(15_000)
        names.forEach { say(it, "live-$it") }
        pass(1_000)
        asked.clear()
        reconnect { names.forEach { say(it, "offline-$it") } }
        pass(2_000)
        assertEquals("the pill does not wait for channels nobody sees", null, chat.connectionStatus.value)
        names.forEach { say(it, "between-$it") }
        pass(12_000)

        names.forEach { assertEquals(listOf("live-$it", "offline-$it", "between-$it"), shown(it)) }
        assertEquals(names.sorted(), asked.map { it.channel }.sorted())
        assertTrue(asked.all { it.after != null })
        assertEquals("the unread line stands above what was missed", names.toSet(), gaps.map { it.channel }.toSet())
    }

    /** Twitch is slow, or the JOINs of the last connection still use up the limit. */
    @Test
    fun aSlowJoinAfterAReconnectDoesNotHoldUpTheChannelOnScreen() {
        openApp()
        pass(15_000)
        say("c1", "live")
        asked.clear()
        confirming = false
        reconnect { say("c1", "offline") }
        pass(2_000)
        assertEquals(listOf("live", "offline"), shown("c1"))
        assertEquals(null, chat.connectionStatus.value)
        say("c1", "between")
        confirming = true
        pass(2_000)
        assertEquals(listOf("live", "offline", "between"), shown("c1"))
        assertEquals(2, askedFor("c1").size)
    }

    @Test
    fun aRefusedSecondRequestLeavesTheChatAsItIs() {
        say("c1", "before")
        openApp()
        say("c1", "between")
        serviceStatus = 429
        pass(200)
        say("c1", "live")
        pass(300_000)
        assertEquals(listOf("before", "live"), shown("c1"))
        assertEquals(emptyList<String>(), noticesIn("c1"))
        assertEquals("asked again without being told to", 2, askedFor("c1").size)
    }

    @Test
    fun aRefusedFirstRequestIsFollowedByNoSecondUntilTheNextConnection() {
        serviceStatus = 429
        runBlocking { auth.addToken("token").getOrThrow() }
        connection.setNetwork(1, validated = true)
        connection.connect("me", "token")
        chat.resync()
        welcome()
        pass(300_000)
        assertTrue("${askedFor("c1").size}", askedFor("c1").size <= 2)
        names.drop(1).forEach { assertEquals(1, askedFor(it).size) }
        asked.clear()
        serviceStatus = 200
        reconnect { say("c7", "offline") }
        pass(15_000)
        assertEquals(names.sorted(), asked.map { it.channel }.sorted())
        assertEquals(listOf("offline"), shown("c7"))
    }

    @Test
    fun aConnectionLostBeforeTheJoinKeepsTheGapOpen() {
        say("c1", "before")
        confirming = false
        openApp()
        say("c1", "between")
        pass(500)
        reconnect { say("c1", "offline") }
        confirming = true
        pass(3_000)
        say("c1", "live")
        pass(1_000)
        assertEquals(listOf("before", "between", "offline", "live"), shown("c1"))
    }

    /** Its answer knows nothing of what was written after it was asked for, so it must not close the new gap. */
    @Test
    fun anAnswerFromBeforeADropDoesNotCloseTheNewGap() {
        say("c1", "before")
        openApp()
        say("c1", "between")
        pass(200)
        requests.hold = { true }
        pass(800)
        val asked = phoneTime()
        say("c1", "live")
        connection.setNetwork(null, validated = false)
        confirmed.clear()
        say("c1", "offline")
        lookedUpAt = asked
        requests.hold = { false }
        requests.answer()
        pass(5_000)
        lookedUpAt = Long.MAX_VALUE
        connection.setNetwork(2, validated = true)
        pass(300)
        welcome()
        pass(3_000)
        assertEquals(listOf("before", "between", "live", "offline"), shown("c1"))
    }

    /** With a second network, the phone moves over while the first JOINs are under way. */
    @Test
    fun aNetworkSwitchWhileJoiningMissesNothing() {
        names.forEach { say(it, "before-$it") }
        openApp()
        pass(400)
        names.forEach { say(it, "between-$it") }
        connection.setNetwork(2, validated = true)
        confirmed.clear()
        pass(1_000)
        welcome()
        names.forEach { say(it, "switched-$it") }
        pass(35_000)
        names.forEach { assertEquals(it, listOf("before-$it", "between-$it", "switched-$it"), shown(it)) }
        assertTrue("${asked.size} requests", asked.size <= 2 * names.size + 1)
        assertTrue(names.drop(20).all { askedFor(it).size == 1 })
    }

    @Test
    fun aChannelRemovedWhileJoiningIsNotAskedFor() {
        openApp()
        pass(1_000)
        scope.launch { channels.remove("c25") }
        pass(30_000)
        assertEquals(emptyList<Asked>(), askedFor("c25"))
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun aChannelOnScreenRemovedBeforeItsJoinIsNotAskedForAgain() {
        neverConfirmed += "c1"
        openApp()
        pass(200)
        scope.launch { channels.remove("c1") }
        pass(30_000)
        assertEquals(1, askedFor("c1").size)
    }

    /** Banned, suspended or renamed: the user sees what the service has, once they look. */
    @Test
    fun aChannelThatIsNeverJoinedIsAskedForOnlyWhenOpened() {
        neverConfirmed += listOf("c1", "c2")
        listOf("c1", "c2").forEach { say(it, "before-$it") }
        openApp()
        pass(300_000)
        assertEquals(1, askedFor("c1").size)
        assertEquals(emptyList<Asked>(), askedFor("c2"))
        chat.windows.setChannels(this, setOf("c2"))
        pass(300_000)
        assertEquals(listOf("before-c2"), shown("c2"))
        assertEquals(1, askedFor("c2").size)
        assertEquals(emptySet<String>(), chat.historyLoading.value)

        reconnect()
        pass(300_000)
        assertEquals("a reconnect asks where somebody looks", listOf(1, 2), listOf(askedFor("c1").size, askedFor("c2").size))
        assertEquals("and does not leave the pill up", null, chat.connectionStatus.value)
    }

    @Test
    fun withRecentMessagesOffNothingIsAskedFor() {
        settings.value = Settings(loadHistory = false)
        openApp()
        pass(15_000)
        reconnect()
        pass(15_000)
        assertEquals(emptyList<Asked>(), asked)
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun switchedOffWhileJoiningNothingMoreIsAskedFor() {
        openApp()
        settings.value = Settings(loadHistory = false)
        pass(30_000)
        assertEquals(listOf("c1"), asked.map { it.channel })
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun aLogoutWhileJoiningEndsAllOfIt() {
        openApp()
        pass(1_000)
        asked.clear()
        connection.disconnect()
        chat.reset()
        pass(60_000)
        assertEquals(emptyList<Asked>(), asked)
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun aMentionInTheGapIsReportedOnceAndAnOldOneNever() {
        settings.value = Settings(mentionKeywords = listOf("ping"))
        listOf("c1", "c2", "c25").forEach { say(it, "old-$it", "ping") }
        pass(60_000)
        openApp()
        say("c1", "between-c1", "ping")
        pass(1_000)
        // Tells how far the phone's clock is off.
        say("c2", "live-c2", "ping")
        pass(4_000)
        say("c25", "between-c25", "ping")
        pass(20_000)
        assertEquals(listOf("between-c1", "between-c25", "live-c2"), mentions.sorted())
        assertEquals("the open channel does not notify", listOf("between-c25", "live-c2"), notified.sorted())
        assertEquals(mapOf("c2" to 1, "c25" to 1), chat.unreadMentions.value)

        reconnect()
        pass(20_000)
        assertEquals("a reconnect reports none again", 3, mentions.size)
    }

    @Test
    fun aMessageDeletedInTheGapStaysDeleted() {
        say("c1", "before")
        openApp()
        say("c1", "between")
        delete("c1", "before")
        delete("c1", "between")
        pass(2_000)
        assertEquals(mapOf("before" to true, "between" to true), items("c1").associate { it.id to it.deleted })
    }
}
