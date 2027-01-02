package me.lesh.chatter.chat

import android.content.ContextWrapper
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.channels.BlockListFiles
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.RemovedPage
import me.lesh.chatter.emotes.CheermoteRepository
import me.lesh.chatter.emotes.EmoteRepository
import me.lesh.chatter.emotes.SevenTvEventClient
import me.lesh.chatter.emotes.SevenTvLiveUpdates
import me.lesh.chatter.eventsub.EventSubClient
import me.lesh.chatter.eventsub.EventSubDelivery
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.EventSubSubscription
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.eventsub.ModAction
import me.lesh.chatter.eventsub.ModTarget
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.net.ChatterApi
import me.lesh.chatter.net.EventSubApi
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.net.ThirdPartyApi
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.testing.FakeKeystore
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.testing.answer
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/** What the chat loads as the connection comes and goes. A guest stands in for a login: it reads the same way. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatRepositoryTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    /** The channels asked for at the recent-messages service, whether for their first load or a gap. */
    private val historyRequests = mutableListOf<String>()

    /** Logins asked for at Twitch's users endpoint, which the ids of the last start make unneeded. */
    private val userRequests = mutableListOf<String>()

    /** When each channel's history was asked for the first time, in the test's time. */
    private val historyAskedAt = mutableMapOf<String, Long>()

    /** How many more times BTTV fails with a 503 for forsen's emotes; its retries wait in between. */
    private var forsenBttvFailures = 0

    /** The one emote BTTV has for forsen. */
    private var forsenEmote = "kept"

    private var historyFails = false

    /** How many more times Twitch fails with a 503 for the chatter list or the unban requests. */
    private var modListFailures = 0

    private var openUnbanRequests = listOf("r1")

    /** When which channel's unban requests were asked for. */
    private val unbanRequestsAsked = mutableListOf<Pair<Long, String?>>()

    /** What Twitch's API is asked with; null for a guest. */
    private var token: String? = "token"

    /** The channel ids asked for Twitch's chatter list. */
    private val chatterRequests = mutableListOf<String>()

    /** The channel ids asked for their Twitch emotes. */
    private val followerRequests = mutableListOf<String>()

    /** The channel ids asked for their FFZ room. */
    private val ffzRoomRequests = mutableListOf<String>()

    /** Whether forsen's history holds a Shared Chat message written in xqc. */
    private var xqcInHistory = false

    /** Whether forsen's history holds a message with a cheer. */
    private var cheerInHistory = false

    /** What Twitch answers about the pin of a channel; empty for a 404. */
    private var pinAnswer = ""

    private val events = MutableSharedFlow<EventSubDelivery>(extraBufferCapacity = 1)

    /** Whether forsen's history holds a gift of two subs to the channel. */
    private var giftInHistory = false

    private val requests = RightHere()

    private val forsenEmotes: (Request) -> Boolean =
        { it.url.host == "api.betterttv.net" && it.url.pathSegments.last() == FORSEN_ID }

    /** A request to Twitch's API for something of forsen's. */
    private fun forsenAt(path: String): (Request) -> Boolean =
        { it.url.encodedPath == path && it.url.queryParameter("broadcaster_id") == FORSEN_ID }

    private val forsenBadges = forsenAt("/helix/chat/badges")
    private val forsenCheermotes = forsenAt("/helix/bits/cheermotes")

    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher(requests))
        .addInterceptor { chain ->
            val url = chain.request().url
            val isHistory = url.host == "recent-messages.robotty.de"
            if (isHistory) {
                historyRequests += url.pathSegments.last()
                historyAskedAt.putIfAbsent(url.pathSegments.last(), scope.currentTime)
            }
            if (url.encodedPath == "/helix/users") userRequests += url.queryParameterValues("login").filterNotNull()
            if (url.encodedPath == "/helix/chat/chatters") chatterRequests += url.queryParameter("broadcaster_id").orEmpty()
            if (url.encodedPath == "/helix/chat/emotes") followerRequests += url.queryParameter("broadcaster_id").orEmpty()
            val forsenBttv = forsenEmotes(chain.request())
            val modList = url.encodedPath == "/helix/chat/chatters" || url.encodedPath == "/helix/moderation/unban_requests"
            val failing = isHistory && historyFails || modList && modListFailures-- > 0 || forsenBttv && forsenBttvFailures-- > 0
            val ffzRoomId = url.pathSegments.last().takeIf { url.host == "api.frankerfacez.com" && "room" in url.pathSegments }
            if (ffzRoomId != null) ffzRoomRequests += ffzRoomId
            val body = when {
                isHistory && xqcInHistory && url.pathSegments.last() == "forsen" -> """{"messages":["${sharedMessage("h1", XQC_ID)}"]}"""
                isHistory && cheerInHistory && url.pathSegments.last() == "forsen" ->
                    """{"messages":["@id=cheer;bits=100;tmi-sent-ts=1000;user-id=5 :a!a@a PRIVMSG #forsen :Cheer100"]}"""
                isHistory && giftInHistory && url.pathSegments.last() == "forsen" -> GIFT_HISTORY
                isHistory -> url.pathSegments.last().let { channel ->
                    """{"messages":["@id=old-$channel;tmi-sent-ts=1000;user-id=5 :a!a@a PRIVMSG #$channel :old"]}"""
                }
                ffzRoomId != null -> """{"room":{"vip_badge":{"2":"${ffzVipBadge(ffzRoomId)}"}},"sets":{}}"""
                forsenBttv -> """{"channelEmotes":[{"id":"1","code":"$forsenEmote"}]}"""
                url.encodedPath == "/helix/chat/badges/global" -> GLOBAL_VIP_BADGE
                url.encodedPath == "/helix/moderation/unban_requests" -> {
                    unbanRequestsAsked += scope.currentTime to url.queryParameter("broadcaster_id")
                    openUnbanRequests.joinToString(",", """{"data":[""", "]}") {
                        """{"id":"$it","user_id":"42","user_login":"viewer","user_name":"Viewer","text":"please","created_at":"2026-11-03T19:59:00Z"}"""
                    }
                }
                url.encodedPath == "/helix/bits/cheermotes" -> CHEERMOTES
                url.encodedPath == "/oauth2/validate" && chain.request().header("Authorization").orEmpty().endsWith(UNBAN_TOKEN) ->
                    """{"login":"mod","user_id":"9","scopes":["moderator:manage:unban_requests"]}"""
                url.encodedPath == "/oauth2/validate" && chain.request().header("Authorization").orEmpty().endsWith(OTHER_TOKEN) ->
                    """{"login":"other","user_id":"10","scopes":["moderator:read:chatters"]}"""
                url.encodedPath == "/oauth2/validate" ->
                    """{"login":"mod","user_id":"9","scopes":["moderator:read:chatters","moderator:manage:chat_messages"]}"""
                url.encodedPath == "/helix/chat/pins" -> pinAnswer
                url.encodedPath == "/helix/users/blocks" -> """{"data":[{"user_id":"6","user_login":"b","display_name":"B"}]}"""
                url.encodedPath == "/helix/users" && shownNames.isNotEmpty() -> shownNames.entries.joinToString(",", """{"data":[""", "]}") { (id, name) ->
                    """{"id":"$id","login":"${if (id == "9") "mod" else "other"}","display_name":"$name"}"""
                }
                url.encodedPath == "/helix/chat/emotes" -> """{"data":[{"id":"1","name":"smile","emote_type":"follower"}]}"""
                url.encodedPath == "/helix/chat/chatters" -> "listed-for-${url.queryParameter("moderator_id")}".let { name ->
                    """{"data":[{"user_id":"7","user_login":"$name","user_name":"$name"}],"total":1}"""
                }
                url.encodedPath == "/helix/channels/followed" ->
                    if (url.queryParameter("user_id") == "9") """{"data":[{}]}""" else """{"data":[]}"""
                else -> ""
            }
            chain.answer(body, if (failing) 503 else if (body.isEmpty()) 404 else 200)
        }
        .build()

    /** By user id; Twitch does not answer while there are none. */
    private val shownNames = mutableMapOf<String, String>()

    /**
     * Runs each request where it is made, so the test's clock covers it. Requests matching [hold]
     * are kept unanswered instead, as from a server that is slow to answer.
     */
    private class RightHere : AbstractExecutorService() {
        var hold: (Request) -> Boolean = { false }
        val held = mutableListOf<Pair<Request, Runnable>>()

        /** Answers the oldest held request matching [what]. */
        fun answer(what: (Request) -> Boolean) = held.removeAt(held.indexOfFirst { what(it.first) }).second.run()

        // OkHttp hands its executor its own call type, which only tells its request by reflection.
        override fun execute(command: Runnable) {
            val request = runCatching { command.javaClass.getMethod("getRequest").invoke(command) as Request }.getOrNull()
            if (request != null && hold(request)) held += request to command else command.run()
        }

        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private class FakeConnection : ChatConnection {
        override val messages = MutableSharedFlow<IrcMessage>(extraBufferCapacity = 1)
        override val state = MutableStateFlow(ConnectionState.Disconnected)
        override val confirmedJoins = MutableStateFlow(emptySet<String>())
        override fun join(channel: String) {
            if (state.value == ConnectionState.Connected && channel != MISTYPED) confirmedJoins.value += channel
        }
        override fun part(channel: String) {
            confirmedJoins.value -= channel
        }
        val sent = mutableListOf<String>()
        override fun sendMessage(login: String, channel: String, text: String, replyParentId: String?) =
            (state.value == ConnectionState.Connected).also { if (it) sent += text }
    }

    private val notices = object : ChatNotices by NoNotices {
        override fun chatNotOpened(channel: String) = "Not opened."
    }

    private val connection = FakeConnection()
    private val context = ContextWrapper(null)
    // A token, so a request for ids would go out and be seen.
    private val helix = HelixApi(http) { token }
    private val thirdParty = ThirdPartyApi(http)
    private val auth: AuthRepository = AuthRepository(MemoryStore(), http).also { it.helix = helix }
    private val emotes: EmoteRepository = EmoteRepository(helix, thirdParty, onFfzRoom = { id, room -> badges.ffzRoom(id, room) })
    private val badges: BadgeRepository =
        BadgeRepository(helix, thirdParty, ChatterApi(http), supporterTitle = { "" }, contributorTitle = { "" }, ffzRoomFromEmotes = { true })
    private val cheermotes = CheermoteRepository(helix)
    // No rule: the chat below needs it before a rule would run.
    private val folder = TemporaryFolder().apply { create() }
    private val blockLists = BlockListFiles(folder.root)
    private val blocked = BlockedUsersRepository(helix, scope, blockLists, io = dispatcher)
    private var blockListLoads = true
    private val channels = ChannelRepository(
        MemoryStore(
            preferencesOf(
                stringPreferencesKey("channels") to "forsen,xqc",
                stringPreferencesKey("channels_muted") to "xqc",
                stringPreferencesKey("last_channel") to "forsen",
                stringPreferencesKey("channel_info") to """[{"login":"forsen","id":"$FORSEN_ID"},{"login":"xqc","id":"$XQC_ID"}]""",
            ),
        ),
        helix,
        scope,
    )
    private val settings = MutableStateFlow(Settings())
    private var settingsRead = CompletableDeferred(Unit)
    private val chat = ChatRepository(
        context, connection, MessageBuilder(emotes, badges, cheers = cheermotes), emotes, badges, cheermotes,
        channels,
        thirdParty, helix, auth, CommandExecutor(context, helix, auth, WhisperSender(context, helix, auth), blocked), notices,
        { _, _ -> null }, NoHoldNotices, ChatterRegistry(), blocked, NoStats,
        MutableStateFlow(emptyList()), settings, events, scope, onWrote = { _, _ -> },
        awaitSettings = { settingsRead.await() },
        worker = dispatcher, io = dispatcher,
    )

    @Before
    fun start() {
        FakeKeystore.install()
        chat.start()
        // The chat waits for the list of whoever logs in, which AppContainer has loaded at every login.
        scope.launch {
            auth.state.map { auth.account?.userId }.distinctUntilChanged().collectLatest {
                if (it != null && blockListLoads) blocked.load(it)
            }
        }
    }

    @After
    fun stop() {
        scope.cancel()
        folder.delete()
    }

    /** [wait] lets what is due run; a test holding a request back must not skip past the waits for it. */
    private fun connect(wait: () -> Unit = { scope.advanceUntilIdle() }) {
        connection.confirmedJoins.value = emptySet()
        connection.state.value = ConnectionState.Connecting
        // Not longer: without a connection the history is asked for after a while anyway.
        settle(100)
        connection.state.value = ConnectionState.Connected
        connection.confirmedJoins.value = setOf("forsen", "xqc")
        wait()
    }

    /** As AppContainer does when somebody starts reading. */
    private fun logIn(wait: () -> Unit = { scope.advanceUntilIdle() }) {
        runBlocking { auth.continueAsGuest() }
        chat.resync()
        connect(wait)
    }

    private fun logOut(wait: () -> Unit = { scope.advanceUntilIdle() }) {
        runBlocking { auth.leaveGuest() }
        connection.state.value = ConnectionState.Disconnected
        chat.reset()
        emotes.clear()
        wait()
    }

    /** Lets what is due within [ms] run. */
    private fun settle(ms: Long = 200) {
        scope.advanceTimeBy(ms)
        scope.runCurrent()
    }

    /** Removes forsen and takes that back, as the undo offer does. */
    private fun removeAndUndo() {
        lateinit var removed: RemovedPage
        scope.launch { removed = channels.remove("forsen")!! }
        settle()
        scope.launch { channels.putBack(removed) }
        settle()
    }

    /** Opens forsen's chat, which is published only while collected, and has someone write there. */
    private fun watchForsenAndWrite() {
        scope.launch { chat.messages("forsen").collect {} }
        connection.messages.tryEmit(IrcMessage.parse("@id=live;tmi-sent-ts=2000;user-id=6 :b!b@b PRIVMSG #forsen :live")!!)
        settle()
    }

    private fun shownInForsen() = chat.messages("forsen").value.map { it.id }

    private fun isHistory(channel: String): (Request) -> Boolean =
        { it.url.host == "recent-messages.robotty.de" && it.url.pathSegments.last() == channel }

    /** When [channel]'s history pill goes away again after a first load: the history is in by then. */
    private fun historyShownAt(channel: String): () -> Long? {
        var shownAt: Long? = null
        scope.launch {
            chat.historyLoading.first { channel in it }
            chat.historyLoading.first { channel !in it }
            shownAt = scope.currentTime
        }
        return { shownAt }
    }

    private fun historyRequestsDuring(what: () -> Unit): List<String> {
        historyRequests.clear()
        what()
        return historyRequests.sorted()
    }

    /** As AppContainer does when a moderator logs in, whose login may list chatters. */
    private fun logInAsMod(token: String = "token", wait: () -> Unit = { scope.advanceUntilIdle() }) {
        runBlocking { auth.addToken(token).getOrThrow() }
        chat.resync()
        connect(wait)
    }

    private fun confirmForsen() {
        connection.messages.tryEmit(IrcMessage.parse("@room-id=$FORSEN_ID :tmi.twitch.tv ROOMSTATE #forsen")!!)
        settle()
    }

    /** Sends as a notification's reply or a planned message does; null while it still waits. */
    private fun sendOnceConnected(maxWaitMs: Long): () -> SendResult? {
        var result: SendResult? = null
        scope.launch { result = chat.sendOnceConnected("forsen", "hi", replyTo = null, account = "9", maxWaitMs = maxWaitMs) }
        scope.runCurrent()
        return { result }
    }

    /** Forsen stays confirmed while the connection is down, which must not pass for being connected. */
    @Test
    fun aMessageSentWhileReconnectingWaitsForTheConnection() {
        logInAsMod()
        confirmForsen()
        connection.state.value = ConnectionState.Connecting
        settle()
        val result = sendOnceConnected(maxWaitMs = 15_000)
        settle(3_000)
        assertEquals(null, result())

        connection.state.value = ConnectionState.Connected
        settle()
        assertEquals(SendResult.Ok, result())
        assertEquals(listOf("hi"), connection.sent)
    }

    @Test
    fun aMessageIsGivenUpOnWhenTheConnectionStaysAway() {
        logInAsMod()
        confirmForsen()
        connection.state.value = ConnectionState.Connecting
        val result = sendOnceConnected(maxWaitMs = 15_000)
        settle(14_000)
        assertEquals(null, result())
        settle(1_000)
        assertEquals(SendResult.NotConnected, result())
        assertEquals(emptyList<String>(), connection.sent)
    }

    /** Answers a notification; null while nothing is known about it yet. */
    private fun answerNotification(maxWaitMs: Long = 15_000): () -> TwitchAnswer? {
        logInAsMod()
        confirmForsen()
        var answer: TwitchAnswer? = null
        scope.launch { answer = chat.sendAndHearBack("forsen", "hi", account = "9", maxWaitMs = maxWaitMs) }
        settle()
        assertEquals(listOf("hi"), connection.sent)
        return { answer }
    }

    @Test
    fun aNotificationsReplyCountsAsSentOnceTwitchTookIt() {
        val answer = answerNotification()
        settle(5_000)
        assertEquals("a slow answer is neither sent nor failed yet", null, answer())
        receive("@id=real :tmi.twitch.tv USERSTATE #forsen")
        assertEquals(TwitchAnswer.Taken, answer())
    }

    @Test
    fun aNotificationsReplyTwitchRefusesDoesNotCountAsSent() {
        val answer = answerNotification()
        receive("@msg-id=msg_followersonly :tmi.twitch.tv NOTICE #forsen :This room is in followers-only mode")
        assertEquals(TwitchAnswer.Refused, answer())
    }

    /** As in a lift: the message went out into a connection that was already dead. */
    @Test
    fun aNotificationsReplyLostWithTheConnectionIsUnconfirmed() {
        val answer = answerNotification()
        connection.state.value = ConnectionState.Connecting
        settle(9_000)
        assertEquals(TwitchAnswer.None, answer())
    }

    @Test
    fun aNotificationsReplyIsUnconfirmedWhenItsTimeIsUp() {
        val answer = answerNotification(maxWaitMs = 2_000)
        settle(2_000)
        assertEquals(TwitchAnswer.None, answer())
    }

    /** The last of several planned messages may find the time to wait used up by those before it. */
    @Test
    fun aMessageGoesOutWithoutTimeToWaitWhenConnected() {
        logInAsMod()
        confirmForsen()
        val result = sendOnceConnected(maxWaitMs = 0)
        settle()
        assertEquals(SendResult.Ok, result())
    }

    @Test
    fun aMentionByTheShownNameFollowsTheAccountAndItsNewName() {
        scope.launch { chat.messages("forsen").collect {} }
        fun mentions(name: String): Boolean {
            val id = "$name-${scope.currentTime}"
            connection.messages.tryEmit(IrcMessage.parse("@id=$id;tmi-sent-ts=2000;user-id=5 :a!a@a PRIVMSG #forsen :@$name hi")!!)
            settle()
            return chat.messages("forsen").value.single { it.id == id }.isMention
        }
        shownNames["9"] = "하루"
        logInAsMod()
        confirmForsen()
        assertTrue(mentions("하루"))

        shownNames["9"] = "봄날"
        runBlocking { auth.refreshProfiles() }
        settle()
        assertTrue(mentions("봄날"))
        assertFalse(mentions("하루"))

        shownNames["10"] = "さくら"
        runBlocking { auth.addToken(OTHER_TOKEN).getOrThrow() }
        chat.resync()
        connect()
        assertTrue(mentions("さくら"))
        assertFalse(mentions("봄날"))
    }

    @Test
    fun loggingOutAndInAgainLoadsTheHistoryOnce() {
        assertEquals(ON_CONNECT, historyRequestsDuring { logIn() })
        logOut()
        assertEquals(ON_CONNECT, historyRequestsDuring { logIn() })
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
        assertEquals(ON_CONNECT, historyRequestsDuring { connect() })
    }

    /** AppContainer reads the cache and the login side by side; the login can be done first. */
    @Test
    fun aLoginReadBeforeTheCacheStillUsesTheCachedIds() {
        logIn()
        assertEquals(emptyList<String>(), userRequests)
    }

    @Test
    fun theHistoryIsAskedForWhileTheEmotesLoadAndGoesInAfterThem() {
        forsenBttvFailures = 1
        val shownAt = historyShownAt("forsen")
        logIn()
        assertEquals(0L, historyAskedAt["forsen"])
        // BTTV answers on its second try, a second or so later.
        val shown = shownAt()!!
        assertTrue("history went in at $shown ms", shown in 1_000L until 3_000L)
    }

    @Test
    fun theHistoryWaitsForSlowEmotesNoLongerThanThreeSeconds() {
        forsenBttvFailures = Int.MAX_VALUE
        val shownAt = historyShownAt("forsen")
        logIn()
        assertEquals(0L, historyAskedAt["forsen"])
        assertEquals(3_000L, shownAt())
    }

    @Test
    fun withoutKeptEmotesTheHistoryWaitsForEveryList() {
        requests.hold = forsenCheermotes
        val shownAt = historyShownAt("forsen")
        logIn()
        assertEquals(3_000L, shownAt())
    }

    /** Lines the user writes meanwhile get theirs from there, and no later answer draws them again. */
    @Test
    fun withoutKeptEmotesTheHistoryWaitsForTheFollowerEmotes() {
        requests.hold = { it.url.encodedPath == "/helix/channels/followed" }
        val shownAt = historyShownAt("forsen")
        runBlocking { auth.addToken("token").getOrThrow() }
        chat.resync()
        connect { settle(100) }
        assertNull(shownAt())
        requests.answer { true }
        settle()
        assertNotNull(shownAt())
        assertNotNull(emotes.lookupOwnTwitch(FORSEN_ID, "smile"))
    }

    /** Only the emote picker shows the channel's name and picture with them. */
    @Test
    fun theHistoryDoesNotWaitForWhoTheFollowerEmotesBelongTo() {
        requests.hold = { it.url.encodedPath == "/helix/users" && it.url.queryParameter("id") == FORSEN_ID }
        val shownAt = historyShownAt("forsen")
        logInAsMod()
        assertEquals(1, requests.held.size)
        assertEquals(0L, shownAt())
        assertNotNull(emotes.lookupOwnTwitch(FORSEN_ID, "smile"))
    }

    private val usersByLogin: (Request) -> Boolean =
        { it.url.encodedPath == "/helix/users" && it.url.queryParameter("login") != null }

    private fun add(channel: String, id: String?) {
        scope.launch { channels.add(channel, id?.let { HelixChannelSearch(it, channel, channel) }) }
    }

    @Test
    fun aChannelAddedWithItsIdDoesNotWaitForTwitchToTellIt() {
        logIn()
        requests.hold = usersByLogin
        val shownAt = historyShownAt("lirik")
        val start = scope.currentTime
        add("lirik", LIRIK_ID)
        settle()
        assertEquals(start, shownAt())
        assertEquals("its name and picture are there too", emptyList<Any>(), requests.held)
        assertTrue(LIRIK_ID in ffzRoomRequests)
    }

    /** The channel opens once it is added, see ChannelActions. */
    @Test
    fun aChannelIsAddedWhileTwitchHasNotToldWhoItIs() {
        logIn()
        requests.hold = usersByLogin
        var added: ChannelRepository.Added? = null
        scope.launch { added = channels.add("lirik") }
        settle()
        assertEquals(ChannelRepository.Added.Channel("lirik"), added)
        assertTrue(requests.held.isNotEmpty())
    }

    @Test
    fun aChannelAddedByNameIsStillLookedUp() {
        logIn()
        requests.hold = usersByLogin
        val shownAt = historyShownAt("lirik")
        add("lirik", id = null)
        settle()
        assertNull(shownAt())
        assertTrue(requests.held.isNotEmpty())
        assertTrue("lirik" !in historyRequests)
    }

    @Test
    fun aChannelRemovedWhileItLoadsLeavesNothingBehind() {
        logIn()
        requests.hold = { LIRIK_ID in it.url.toString() }
        add("lirik", LIRIK_ID)
        settle()
        scope.launch { channels.remove("lirik") }
        settle()
        requests.hold = { false }
        while (requests.held.isNotEmpty()) requests.answer { true }
        scope.advanceUntilIdle()
        assertTrue("lirik" !in chat.historyLoading.value)
        assertEquals(emptyList<Any>(), chat.messages("lirik").value)
        assertNull(emotes.lookupOwnTwitch(LIRIK_ID, "smile"))
        assertTrue(emotes.available(LIRIK_ID).none { it.isChannel })
    }

    @Test
    fun severalChannelsAddedAtOnceEachLoadUnderTheirOwnId() {
        logInAsMod()
        ffzRoomRequests.clear()
        historyRequests.clear()
        add("lirik", LIRIK_ID)
        add("shroud", "37402112")
        add("summit1g", "26490481")
        scope.advanceUntilIdle()
        assertEquals(listOf("lirik", "shroud", "summit1g"), historyRequests.sorted())
        assertEquals(listOf(LIRIK_ID, "26490481", "37402112"), ffzRoomRequests.sorted())
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    /** As after a start that found the emotes of the last one on the phone. */
    private fun keepForsenEmotes() {
        scope.launch { emotes.loadChannel(FORSEN_ID, userId = null) }
        scope.advanceUntilIdle()
    }

    @Test
    fun withKeptEmotesTheHistoryWaitsForNeitherEmotesNorCheermotes() {
        keepForsenEmotes()
        forsenEmote = "old"
        requests.hold = { forsenEmotes(it) || forsenCheermotes(it) }
        val shownAt = historyShownAt("forsen")
        val start = scope.currentTime
        logIn { settle() }
        assertEquals(start, shownAt())
        watchForsenAndWrite()
        fun historyLine() = chat.messages("forsen").value.first { it.id == "old-forsen" }.segments.single()
        assertEquals(Segment.Text("old"), historyLine())
        requests.answer(forsenEmotes)
        settle()
        assertTrue("an emote added since the last start still gets in", historyLine() is Segment.EmoteSeg)
    }

    @Test
    fun withKeptEmotesTheHistoryWaitsForSlowBadges() {
        keepForsenEmotes()
        requests.hold = forsenBadges
        val shownAt = historyShownAt("forsen")
        val start = scope.currentTime
        logIn { settle(100) }
        assertNull(shownAt())
        requests.answer(forsenBadges)
        settle()
        assertEquals(start + 200, shownAt())
    }

    @Test
    fun withKeptEmotesTheHistoryWaitsForSlowBadgesNoLongerThanHalfASecond() {
        keepForsenEmotes()
        requests.hold = forsenBadges
        val shownAt = historyShownAt("forsen")
        val start = scope.currentTime
        logIn { settle(1_000) }
        assertEquals(start + 500, shownAt())
    }

    /** Cheermotes that arrive later change no message already shown. */
    @Test
    fun aHistoryWithACheerWaitsForSlowCheermotes() {
        keepForsenEmotes()
        cheerInHistory = true
        requests.hold = forsenCheermotes
        val shownAt = historyShownAt("forsen")
        logIn { settle(100) }
        assertNull(shownAt())
        requests.answer(forsenCheermotes)
        watchForsenAndWrite()
        assertTrue(chat.messages("forsen").value.first { it.id == "cheer" }.segments.single() is Segment.Cheer)
    }

    @Test
    fun aHistoryWithACheerWaitsForSlowCheermotesNoLongerThanHalfASecond() {
        keepForsenEmotes()
        cheerInHistory = true
        requests.hold = forsenCheermotes
        val shownAt = historyShownAt("forsen")
        val start = scope.currentTime
        logIn { settle(1_000) }
        assertEquals(start + 500, shownAt())
    }

    /** Twitch gives a guest no cheermotes. */
    @Test
    fun whoLogsInAfterReadingAsAGuestSeesCheers() {
        token = null
        logIn()
        assertNull(cheermotes.lookup(FORSEN_ID, "Cheer"))
        token = "token"
        logInAsMod()
        connect()
        assertNotNull(cheermotes.lookup(FORSEN_ID, "Cheer"))
    }

    @Test
    fun aRoomFoundBeforeTheChannelLoadsSharesItsBadgeLoad() {
        keepForsenEmotes()
        requests.hold = forsenBadges
        confirmForsen()
        val shownAt = historyShownAt("forsen")
        logIn { settle(100) }
        assertNull(shownAt())
        assertEquals(1, requests.held.size)
        requests.answer(forsenBadges)
        settle()
        assertNotNull(shownAt())
    }

    @Test
    fun aChannelPutBackWhileItsBadgesWereWaitedForLoadsAnew() {
        keepForsenEmotes()
        requests.hold = forsenBadges
        logIn { settle(50) }
        removeAndUndo()
        watchForsenAndWrite() // the first load would have stopped waiting by now
        assertEquals(emptyList<String>(), shownInForsen())
        requests.answer(forsenBadges)
        settle()
        assertEquals("the cancelled load's answer counts for nothing", emptyList<String>(), shownInForsen())
        requests.answer(forsenBadges)
        settle()
        assertEquals(listOf("old-forsen", "live"), shownInForsen())
    }

    @Test
    fun aFailedHistoryIsReportedOnceTheEmotesWereWaitedFor() {
        historyFails = true
        val failed = mutableListOf<String>()
        scope.launch { chat.historyFailed.collect { failed += it } }
        logIn()
        // Once on the first load, and once more as the connection comes up.
        assertEquals(setOf("forsen", "xqc"), failed.toSet())
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun noHistoryIsAskedForWhenItIsSwitchedOff() {
        settings.value = Settings(loadHistory = false)
        assertEquals(emptyList<String>(), historyRequestsDuring { logIn() })
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    /** Right after the start the settings still hold their defaults, with the history on. */
    @Test
    fun theHistoryWaitsForTheStoredSettings() {
        settingsRead = CompletableDeferred()
        assertEquals(emptyList<String>(), historyRequestsDuring { logIn() })
        settings.value = Settings(loadHistory = false)
        assertEquals(emptyList<String>(), historyRequestsDuring { settingsRead.complete(Unit).also { settle(5_000) } })
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun theHistoryComesOnceTheStoredSettingsAreThere() {
        settingsRead = CompletableDeferred()
        logIn()
        assertEquals(ON_CONNECT, historyRequestsDuring { settingsRead.complete(Unit).also { settle(5_000) } })
    }

    /** A VIP's message in forsen's chat, written in [sourceRoomId] while the two share their chat. */
    private fun sharedMessage(id: String, sourceRoomId: String) =
        "@badges=;display-name=A;id=$id;room-id=$FORSEN_ID;source-room-id=$sourceRoomId;source-id=s$id;source-badges=vip/1;" +
            "tmi-sent-ts=1789992000000;user-id=77 :a!a@a.tmi.twitch.tv PRIVMSG #forsen :hello $id"

    private fun receive(line: String) {
        connection.messages.tryEmit(IrcMessage.parse(line)!!)
        scope.advanceUntilIdle()
    }

    private fun ffzVipBadge(channelId: String) = "https://cdn.frankerfacez.com/room-badge/vip/id/$channelId/2"

    @Test
    fun hiddenDeletedMessagesComeBackOnceTheUserIsAMod() {
        settings.value = Settings(loadHistory = false, deletedMessages = DeletedMessages.Hidden)
        logIn()
        watchForsenAndWrite()
        receive("@target-msg-id=live;login=b :tmi.twitch.tv CLEARMSG #forsen :live")
        assertEquals(emptyList<String>(), shownInForsen())

        receive("@badges=moderator/1 :tmi.twitch.tv USERSTATE #forsen")
        assertEquals(emptyList<String>(), shownInForsen())
        settings.value = settings.value.copy(showDeletedWhereMod = true)
        settle()
        assertEquals(listOf("live"), shownInForsen())

        receive("@badges= :tmi.twitch.tv USERSTATE #forsen")
        assertEquals(emptyList<String>(), shownInForsen())
    }

    @Test
    fun aGiftOfManySubsInTheHistoryIsOneLineToo() {
        giftInHistory = true
        settings.value = Settings(giftsInOneLine = true)
        logIn()
        watchForsenAndWrite()
        assertEquals(listOf("gift", "live"), shownInForsen())
    }

    @Test
    fun aBlockedPersonIsNoLongerSuggested() {
        fun suggested(): List<String> {
            var names = emptyList<String>()
            scope.launch { names = chat.chatters("forsen").also { assertEquals(it, chat.chattersEverywhere()) } }
            settle()
            return names
        }
        val troll = HelixBlockedUser("5", "troll", "Troll")
        fun write(id: String) = receive("@display-name=Troll;id=$id;tmi-sent-ts=2000;user-id=5 :troll!a@a PRIVMSG #forsen :hi")
        settings.value = Settings(loadHistory = false)
        logInAsMod()
        write("1")
        assertEquals(listOf("Troll"), suggested())

        scope.launch { blocked.change(troll, blocked = true, helix) }
        settle()
        assertEquals(emptyList<String>(), suggested())
        write("2")
        assertEquals(emptyList<String>(), suggested())

        scope.launch { blocked.change(troll, blocked = false, helix) }
        settle()
        assertEquals(listOf("Troll"), suggested())
    }

    @Test
    fun aPartnerThatIsNotOpenWearsItsOwnFfzBadges() {
        logInAsMod()
        scope.launch { badges.loadGlobal() }
        scope.advanceUntilIdle()
        receive(sharedMessage("1", PARTNER_ID))
        assertEquals(ffzVipBadge(PARTNER_ID), badges.resolve(PARTNER_ID, "vip/1", null).single().url)
        assertEquals(listOf(PARTNER_ID, FORSEN_ID, XQC_ID).sorted(), ffzRoomRequests.sorted())
    }

    @Test
    fun anOpenPartnerNamedInTheHistoryIsAskedForOnce() {
        xqcInHistory = true
        logInAsMod()
        assertEquals(1, ffzRoomRequests.count { it == XQC_ID })
    }

    @Test
    fun theOldHistoryOfAChannelPutBackDoesNotCutItsNewLoadShort() {
        requests.hold = { isHistory("forsen")(it) || forsenEmotes(it) }
        logIn { settle() }
        settle(4_000) // the first load now only waits for its history
        removeAndUndo()
        watchForsenAndWrite()
        requests.answer(isHistory("forsen")) // the old load's
        settle()
        assertEquals(emptyList<String>(), shownInForsen())
        assertTrue("forsen" in chat.historyLoading.value)
        // The new load goes on as usual.
        requests.answer(isHistory("forsen"))
        settle(3_000)
        assertEquals(listOf("old-forsen", "live"), shownInForsen())
    }

    @Test
    fun anotherChannelsOldHistoryLeavesAChannelPutBackLoading() {
        requests.hold = isHistory("xqc")
        logIn { settle() }
        requests.hold = { isHistory("forsen")(it) || isHistory("xqc")(it) }
        removeAndUndo()
        settle(4_000)
        requests.answer(isHistory("xqc"))
        settle()
        assertTrue("forsen" in chat.historyLoading.value)
    }

    @Test
    fun theOldFailedHistoryOfAChannelPutBackIsNotReported() {
        val failed = mutableListOf<String>()
        scope.launch { chat.historyFailed.collect { failed += it } }
        requests.hold = isHistory("forsen")
        logIn { settle() }
        settle(4_000)
        requests.hold = { false }
        removeAndUndo()
        watchForsenAndWrite()
        settle(4_000)
        assertEquals(listOf("old-forsen", "live"), shownInForsen())
        historyFails = true
        requests.answer(isHistory("forsen"))
        settle()
        historyFails = false
        assertEquals(emptyList<String>(), failed)
        // Nor is it asked for twice on the next connection.
        assertEquals(ON_CONNECT, historyRequestsDuring { connect { settle(4_000) } })
    }

    @Test
    fun aLogoutEndsALoadStillWaitingForEmotes() {
        requests.hold = forsenEmotes
        logIn { settle() }
        settle(1_000)
        logOut { settle() }
        logIn { settle() }
        watchForsenAndWrite()
        settle(1_600) // 3 s after the first load began, not yet after the second
        assertEquals(emptyList<String>(), shownInForsen())
        assertTrue("forsen" in chat.historyLoading.value)
    }

    /** The channels' ids stay for the next login, so they alone must not keep the subscriptions. */
    @Test
    fun aLogoutEndsTheSevenTvSubscriptions() {
        val sockets = FakeWebSockets()
        val client = SevenTvEventClient(sockets, scope.backgroundScope, clock = { scope.currentTime + 1_000 })
        SevenTvLiveUpdates(context, client, emotes, badges, chat, auth.state, settings, { settingsRead.await() }, scope.backgroundScope, io = dispatcher).start()
        chat.windows.setVisible(this, visible = true, channels = setOf("forsen"))
        logIn { settle() }
        val connection = sockets.opened.last()
        connection.receive("""{"op":1,"d":{"heartbeat_interval":45000,"subscription_limit":500}}""")
        settle()
        assertTrue(connection.sent.any { FORSEN_ID in it })

        logOut { settle(5_000) }
        assertTrue("without subscriptions the connection closes", sockets.opened.all { it.closed })

        logIn { settle() }
        assertFalse("the next login has them again", sockets.opened.last().closed)
    }

    @Test
    fun sevenTvIsNotConnectedWhileItIsSwitchedOff() {
        settingsRead = CompletableDeferred()
        val sockets = FakeWebSockets()
        val client = SevenTvEventClient(sockets, scope.backgroundScope, clock = { scope.currentTime + 1_000 })
        SevenTvLiveUpdates(context, client, emotes, badges, chat, auth.state, settings, { settingsRead.await() }, scope.backgroundScope, io = dispatcher).start()
        chat.windows.setVisible(this, visible = true, channels = setOf("forsen"))
        logIn { settle() }
        settings.value = Settings(emoteProviders = emptySet(), badgeProviders = emptySet())
        settingsRead.complete(Unit)
        settle()
        assertEquals(0, sockets.opened.size)
    }

    /** What Twitch answers a JOIN with, and USERSTATE with every message of the user too. */
    private fun joined(channel: String, id: String, badges: String) {
        connection.messages.tryEmit(IrcMessage.parse("@badges=$badges :tmi.twitch.tv USERSTATE #$channel")!!)
        settle()
        connection.messages.tryEmit(IrcMessage.parse("@room-id=$id :tmi.twitch.tv ROOMSTATE #$channel")!!)
        settle()
    }

    private fun namesIn(channel: String): List<String> {
        var names = emptyList<String>()
        scope.launch { names = chat.chatters(channel) }
        settle()
        return names
    }

    @Test
    fun chattersAreAskedForOnceAndOnlyWhereTheUserModerates() {
        logInAsMod()
        joined("forsen", FORSEN_ID, "moderator/1")
        joined("xqc", XQC_ID, "vip/1")
        joined("forsen", FORSEN_ID, "moderator/1")
        assertEquals(listOf(FORSEN_ID), chatterRequests)
        assertTrue("listed-for-9" in namesIn("forsen"))
    }

    @Test
    fun chattersAreAskedForAgainWhenTwitchDoesNotAnswer() {
        logInAsMod()
        modListFailures = 1
        joined("forsen", FORSEN_ID, "moderator/1")
        assertFalse("listed-for-9" in namesIn("forsen"))
        settle(60_000)
        assertTrue("listed-for-9" in namesIn("forsen"))
        assertEquals(2, chatterRequests.size)
    }

    @Test
    fun unbanRequestsAreAskedForAgainWhenTwitchDoesNotAnswer() {
        logInAsMod(UNBAN_TOKEN)
        modListFailures = 2
        joined("forsen", FORSEN_ID, "moderator/1")
        assertEquals(emptyMap<String, List<UnbanRequest>>(), chat.unbanRequests.pending.value)
        settle(120_000)
        assertEquals(listOf("r1"), chat.unbanRequests.pending.value["forsen"]?.map { it.id })
    }

    @Test
    fun unbanRequestsThatCameInWithoutAConnectionShowOnceItIsBack() {
        logInAsMod(UNBAN_TOKEN)
        joined("forsen", FORSEN_ID, "moderator/1")
        connection.state.value = ConnectionState.WaitingForNetwork
        openUnbanRequests = listOf("r1", "r2")
        settle(20_000)
        connect { settle(120_000) }
        assertEquals(listOf("r1", "r2"), chat.unbanRequests.pending.value["forsen"]?.map { it.id })
    }

    /** Twitch's side of a real [EventSubClient], subscribed to the unban requests of forsen. */
    private inner class EventSubServer {
        private val sockets = FakeWebSockets()
        private val api = object : EventSubApi {
            override suspend fun subscribe(type: String, version: String, condition: Map<String, String>, sessionId: String) = "$type@$sessionId"
            override suspend fun unsubscribe(subscriptionId: String) = Unit
            override suspend fun findSubscription(type: String, condition: Map<String, String>, sessionId: String): String? = null
        }

        init {
            // As after a phone's start, not at the time of day.
            val client = EventSubClient(sockets, { api }, scope, clock = { scope.currentTime + 1_000 })
            scope.launch { client.events.collect(events::emit) }
            client.update("9", listOf(EventSubSubscription("channel.unban_request.create", "1", mapOf("broadcaster_user_id" to FORSEN_ID, "moderator_user_id" to "9"))))
            welcome()
        }

        private fun welcome() {
            val session = "s${sockets.opened.size}"
            sockets.opened.last().receive(
                """{"metadata":{"message_id":"w-$session","message_type":"session_welcome"},
                   "payload":{"session":{"id":"$session","keepalive_timeout_seconds":600}}}""",
            )
            settle()
        }

        fun lose() = sockets.opened.last().fail()

        fun comeBack() {
            settle(5_000)
            assertEquals(2, sockets.opened.size)
            welcome()
        }
    }

    private fun waitingInForsen() = chat.unbanRequests.pending.value["forsen"]?.map { it.id }

    /** Twitch drops EventSub's connection alone too, and what happens until it is back is not told later. */
    @Test
    fun unbanRequestsThatCameInOrWereAnsweredWithoutEventSubAreRightOnceItIsBack() {
        openUnbanRequests = listOf("r1", "r2")
        logInAsMod(UNBAN_TOKEN) { settle(5_000) }
        joined("forsen", FORSEN_ID, "moderator/1")
        val eventSub = EventSubServer()
        unbanRequestsAsked.clear()
        settle(180_000)
        assertEquals("the first session has missed nothing", emptyList<Pair<Long, String?>>(), unbanRequestsAsked)
        assertEquals(listOf("r1", "r2"), waitingInForsen())

        eventSub.lose()
        openUnbanRequests = listOf("r2", "r3")
        eventSub.comeBack()
        settle(120_000)
        assertEquals(listOf("r2", "r3"), waitingInForsen())
        assertEquals(1, unbanRequestsAsked.size)
    }

    @Test
    fun whereBothConnectionsComeBackTheUnbanRequestsAreAskedForOnce() {
        logInAsMod(UNBAN_TOKEN) { settle(5_000) }
        joined("forsen", FORSEN_ID, "moderator/1")
        joined("xqc", XQC_ID, "moderator/1")
        val eventSub = EventSubServer()
        unbanRequestsAsked.clear()

        eventSub.lose()
        connection.state.value = ConnectionState.WaitingForNetwork
        connect { settle(5_000) }
        eventSub.comeBack()
        settle(600_000)
        assertEquals(listOf(FORSEN_ID, XQC_ID).sorted(), unbanRequestsAsked.map { it.second.orEmpty() }.sorted())
    }

    @Test
    fun aConnectionThatKeepsDroppingAsksForTheUnbanRequestsOnceAndOneChannelAfterTheOther() {
        logInAsMod(UNBAN_TOKEN)
        joined("forsen", FORSEN_ID, "moderator/1")
        joined("xqc", XQC_ID, "moderator/1")
        unbanRequestsAsked.clear()
        repeat(5) { connect { settle(30_000) } }
        assertEquals(emptyList<Pair<Long, String?>>(), unbanRequestsAsked)

        settle(3_600_000L)
        assertEquals(setOf(FORSEN_ID, XQC_ID), unbanRequestsAsked.map { it.second }.toSet())
        val (first, second) = unbanRequestsAsked.map { it.first }
        assertTrue("$first, $second", second > first)
    }

    /** As where Twitch is down for longer, or refuses. */
    @Test
    fun theChattersAreGivenUpOnAfterAFewTries() {
        logInAsMod()
        modListFailures = Int.MAX_VALUE
        joined("forsen", FORSEN_ID, "moderator/1")
        settle(24 * 3_600_000L)
        assertEquals(4, chatterRequests.size)
    }

    @Test
    fun whereTheUserIsNoLongerModTheChattersAreNotAskedForAgain() {
        logInAsMod()
        modListFailures = Int.MAX_VALUE
        joined("forsen", FORSEN_ID, "moderator/1")
        joined("forsen", FORSEN_ID, "")
        settle(3_600_000L)
        assertEquals(1, chatterRequests.size)
    }

    @Test
    fun whoeverIsMadeModWhileReadingIsSuggestedEveryoneInTheChat() {
        logInAsMod()
        joined("forsen", FORSEN_ID, "")
        assertFalse("listed-for-9" in namesIn("forsen"))
        joined("forsen", FORSEN_ID, "moderator/1")
        assertTrue("listed-for-9" in namesIn("forsen"))
    }

    @Test
    fun theNextAccountGetsTheChattersWhereItModerates() {
        logInAsMod()
        joined("forsen", FORSEN_ID, "moderator/1")
        runBlocking { auth.addToken(OTHER_TOKEN).getOrThrow() }
        chat.resync()
        settle()
        joined("forsen", FORSEN_ID, "moderator/1")
        assertTrue("listed-for-10" in namesIn("forsen"))
    }

    @Test
    fun theNextAccountGetsItsOwnFollowerEmotes() {
        logInAsMod()
        followerRequests.clear()
        chat.resync()
        settle(3_000)
        assertEquals(listOf(FORSEN_ID, XQC_ID), followerRequests.sorted())
    }

    /** The first account follows forsen, the other one does not. */
    @Test
    fun aSwitchWhileTheEmotesStillLoadKeepsThePreviousAccountsFollowerEmotesAway() {
        requests.hold = forsenEmotes
        runBlocking { auth.addToken("token").getOrThrow() }
        chat.resync()
        connect { settle() }
        assertNotNull(emotes.lookupOwnTwitch(FORSEN_ID, "smile"))
        // Waits for the emotes of forsen, which BTTV holds up.
        chat.resync()
        settle()

        runBlocking { auth.addToken(OTHER_TOKEN).getOrThrow() }
        emotes.clearAccountEmotes()
        requests.answer(forsenEmotes)
        settle()
        assertNull("before the other account's turn", emotes.lookupOwnTwitch(FORSEN_ID, "smile"))
        chat.resync()
        settle()
        assertNull(emotes.lookupOwnTwitch(FORSEN_ID, "smile"))
    }

    /**
     * Has `b`, whom the user blocks, mention them while Twitch has not sent the block list yet.
     * Returns the mentions that notify.
     */
    private fun mentionsByABlockedPersonBeforeTheListIsIn(): List<String> {
        requests.hold = { it.url.encodedPath == "/helix/users/blocks" }
        val notified = mutableListOf<String>()
        scope.launch { chat.mentionEvents.collect { notified += it.item.id } }
        logInAsMod { settle() }
        connection.messages.tryEmit(IrcMessage.parse("@id=ping;tmi-sent-ts=2000;user-id=6 :b!b@b PRIVMSG #forsen :hi @mod")!!)
        settle()
        assertEquals("Twitch still has to answer", 1, requests.held.size)
        return notified
    }

    /** What happened on every start before the list was kept, and still does on the first one. */
    @Test
    fun aBlockedPersonsMentionNotifiesWhileNoBlockListIsKnown() {
        assertEquals(listOf("ping"), mentionsByABlockedPersonBeforeTheListIsIn())
        requests.answer { true }
        scope.launch { chat.messages("forsen").collect {} }
        settle()
        assertEquals("only the chat is cleaned up afterwards", listOf("old-forsen"), shownInForsen())
    }

    @Test
    fun aBlockedPersonsMentionDoesNotNotifyWithAKeptBlockList() {
        blockLists.write("9", listOf(HelixBlockedUser("6", "b", "B")))
        assertEquals(emptyList<String>(), mentionsByABlockedPersonBeforeTheListIsIn())
        assertEquals(emptyMap<String, Int>(), chat.unreadMentions.value)
        scope.launch { chat.messages("forsen").collect {} }
        settle()
        assertEquals(listOf("old-forsen"), shownInForsen())
    }

    /** Reading the file can in theory take longer than Twitch: what comes before then waits. */
    @Test
    fun messagesAndHistoryWaitForTheKeptBlockList() {
        blockLists.write("9", listOf(HelixBlockedUser("6", "b", "B"), HelixBlockedUser("5", "a", "A")))
        blockListLoads = false
        runBlocking { auth.addToken("token").getOrThrow() }
        chat.resync()
        connect { settle() }
        scope.launch { chat.messages("forsen").collect {} }
        connection.messages.tryEmit(IrcMessage.parse("@id=blocked;tmi-sent-ts=2000;user-id=6 :b!b@b PRIVMSG #forsen :hi")!!)
        settle()
        connection.messages.tryEmit(IrcMessage.parse("@id=fine;tmi-sent-ts=3000;user-id=7 :c!c@c PRIVMSG #forsen :hi")!!)
        settle()
        assertEquals(emptyList<String>(), shownInForsen())

        requests.hold = { it.url.encodedPath == "/helix/users/blocks" }
        scope.launch { blocked.load("9") }
        settle()
        assertEquals(listOf("fine"), shownInForsen())
    }

    /** Adds [channel] while connected, where the history has nothing, and returns the texts in its chat. */
    private fun textsIn(channel: String): () -> List<String?> {
        settings.value = Settings(loadHistory = false)
        logIn()
        scope.launch { chat.messages(channel).collect {} }
        scope.launch { channels.add(channel) }
        settle(10_000)
        return { chat.messages(channel).value.map { it.text } }
    }

    @Test
    fun aChannelTwitchNeverAnswersForSaysSoOnce() {
        val shown = textsIn(MISTYPED)
        assertEquals("a slow answer is waited for", emptyList<String>(), shown())
        settle(20_000)
        assertEquals(listOf("Not opened."), shown())
        connect()
        settle(60_000)
        assertEquals(listOf("Not opened."), shown())
    }

    @Test
    fun timeWithoutAConnectionDoesNotCountAsNoAnswer() {
        val shown = textsIn(MISTYPED)
        connection.state.value = ConnectionState.WaitingForNetwork
        settle(60_000)
        assertEquals(emptyList<String>(), shown())
        connection.state.value = ConnectionState.Connected
        settle(30_000)
        assertEquals(listOf("Not opened."), shown())
    }

    @Test
    fun aQuietChannelIsNotTakenForAMissingOne() {
        val shown = textsIn("lirik")
        settle(60_000)
        assertEquals(emptyList<String>(), shown())
    }

    @Test
    fun whatTwitchSaysAboutTheChannelIsEnough() {
        val shown = textsIn(MISTYPED)
        connection.messages.tryEmit(IrcMessage.parse("@msg-id=msg_banned :tmi.twitch.tv NOTICE #$MISTYPED :You are banned.")!!)
        settle(60_000)
        assertEquals(listOf("You are banned."), shown())
    }

    /** Moderates forsen on a phone that is [PHONE_AHEAD_MS] ahead of Twitch, and returns Twitch's time. */
    private fun modOnAFastPhone(): Long {
        logInAsMod()
        joined("forsen", FORSEN_ID, "moderator/1")
        scope.launch { chat.messages("forsen").collect {} }
        val twitchTime = System.currentTimeMillis() - PHONE_AHEAD_MS
        connection.messages.tryEmit(IrcMessage.parse("@id=live;tmi-sent-ts=$twitchTime;user-id=6 :b!b@b PRIVMSG #forsen :live")!!)
        settle()
        return twitchTime
    }

    @Test
    fun aModOnAFastPhoneSeesAHeldMessage() {
        val twitchTime = modOnAFastPhone()
        val held = EventSubEvent.AutoModHeld(
            channelId = FORSEN_ID, messageId = "held", userId = "7", login = "viewer", displayName = "Viewer", text = "some text",
            fragments = emptyList(), reason = HoldReason.BlockedTerm, heldAt = twitchTime,
        )
        events.tryEmit(EventSubDelivery(owner = "9", held))
        settle()
        assertEquals(listOf("held"), chat.messages("forsen").value.mapNotNull { it.autoMod?.messageId })
    }

    @Test
    fun eventSubTellsTheUsersOwnTimeoutFromAnotherMods() {
        logInAsMod()
        joined("forsen", FORSEN_ID, "moderator/1")
        fun replacedAfterATimeoutBy(moderatorId: String): Penalty? {
            val given = chat.penalized.given.asking("forsen", ChatCommand.Timeout("viewer", 600, null))!!
            val timeout = ModAction.Timeout(ModTarget("viewer", "Viewer"), 600, reason = null)
            events.tryEmit(EventSubDelivery(owner = "9", EventSubEvent.Moderation(FORSEN_ID, "Somebody", moderatorId, timeout)))
            settle()
            return given.replacedBy.value
        }
        assertNull(replacedAfterATimeoutBy("9"))
        assertTrue(replacedAfterATimeoutBy("8") is Penalty.TimedOut)
    }

    @Test
    fun aModOnAFastPhoneSeesAPinUntilTwitchEndsIt() {
        val twitchTime = modOnAFastPhone()
        fun pinnedUntil(end: Long): String? {
            pinAnswer = """{"data":[{"broadcaster_user_id":"$FORSEN_ID","message_id":"p","sender_user_id":"7","sender_user_login":"viewer",""" +
                """"sender_user_name":"Viewer","pinned_by_user_name":"Mod","message":{"text":"read the rules","fragments":[]},""" +
                """"starts_at":"${Instant.ofEpochMilli(twitchTime - 60_000)}","ends_at":"${Instant.ofEpochMilli(end)}"}]}"""
            scope.launch { chat.pins.refresh("forsen") }
            settle()
            return chat.pins.pins.value["forsen"]?.item?.text
        }
        assertEquals("read the rules", pinnedUntil(twitchTime + 4 * 60_000))
        assertNull(pinnedUntil(twitchTime - 1_000))
    }

    private companion object {
        const val PHONE_AHEAD_MS = 11 * 60_000L

        /** Forsen is on screen: asked for at once, and for what was written until its JOIN. */
        val ON_CONNECT = listOf("forsen", "forsen", "xqc")

        const val OTHER_TOKEN = "other"
        const val UNBAN_TOKEN = "unban-token"

        /** A name Twitch never answers the JOIN of. */
        const val MISTYPED = "forsenn"

        const val FORSEN_ID = "22484632"
        const val XQC_ID = "71092938"

        /** A channel added during a test. */
        const val LIRIK_ID = "23161357"

        /** A Shared Chat partner that is not open. */
        const val PARTNER_ID = "555"

        const val GIFT_HISTORY =
            """{"messages":["@id=gift;msg-id=submysterygift;msg-param-community-gift-id=7;tmi-sent-ts=1000 :tmi.twitch.tv USERNOTICE #forsen",""" +
                """"@id=a;msg-id=subgift;msg-param-community-gift-id=7;msg-param-recipient-user-name=a;tmi-sent-ts=1001 :tmi.twitch.tv USERNOTICE #forsen",""" +
                """"@id=b;msg-id=subgift;msg-param-community-gift-id=7;msg-param-recipient-user-name=b;tmi-sent-ts=1002 :tmi.twitch.tv USERNOTICE #forsen"]}"""

        const val CHEERMOTES =
            """{"data":[{"prefix":"Cheer","tiers":[{"min_bits":1,"color":"#979797","images":{"dark":{"animated":""" +
                """{"2":"https://d3aqoihi2n8ty8.cloudfront.net/actions/cheer/dark/animated/1/2.gif"}}}}]}]}"""

        const val GLOBAL_VIP_BADGE =
            """{"data":[{"set_id":"vip","versions":[{"id":"1","title":"VIP",""" +
                """"image_url_1x":"https://static-cdn.jtvnw.net/badges/v1/vip/1",""" +
                """"image_url_2x":"https://static-cdn.jtvnw.net/badges/v1/vip/2"}]}]}"""
    }
}
