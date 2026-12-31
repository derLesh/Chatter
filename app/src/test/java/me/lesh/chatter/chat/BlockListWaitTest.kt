package me.lesh.chatter.chat

import android.content.ContextWrapper
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.auth.AccountBound
import me.lesh.chatter.auth.AccountLifecycle
import me.lesh.chatter.auth.AccountStore
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.auth.StoredAccount
import me.lesh.chatter.badges.BadgeRepository
import me.lesh.chatter.channels.BlockListFiles
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.emotes.CheermoteRepository
import me.lesh.chatter.emotes.EmoteRepository
import me.lesh.chatter.irc.ChatConnector
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.net.ChatterApi
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.ThirdPartyApi
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.MemoryStore
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * Messages wait for the block list kept on the phone. Whatever happens to the login, that wait ends
 * with the read of the file, here [READ_MS] after it. Twitch never sends its own list, so nothing
 * else can end it. The login, the lifecycle, the connection, the chat and the files are the real ones.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BlockListWaitTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)

    private val folder = TemporaryFolder().apply { create() }
    private val files = BlockListFiles(folder.root).apply {
        // Each blocks someone the other one does not.
        write(LESH, listOf(HelixBlockedUser("71", "blockedbylesh")))
        write(OTHER, listOf(HelixBlockedUser("72", "blockedbyother")))
    }

    private var readsHang = false
    private var nobodyLoads = false

    private val disk = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (readsHang) return
            scope.launch {
                delay(READ_MS)
                block.run()
            }
        }
    }

    private val refused = mutableSetOf<String>()
    private var blockListRequests = 0

    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher(RightHere()))
        .addInterceptor { chain ->
            val url = chain.request().url
            val token = chain.request().header("Authorization").orEmpty().substringAfter(' ')
            val (code, body) = when {
                url.encodedPath == "/oauth2/validate" -> (if (token in refused) 401 else 200) to
                    """{"login":"${loginOf(token)}","user_id":"${token.substringBefore('-')}","client_id":"","scopes":[],"expires_in":0}"""
                url.encodedPath == "/oauth2/token" -> 200 to """{"access_token":"1-renewed","expires_in":14400}"""
                url.encodedPath == "/helix/users/blocks" -> {
                    blockListRequests++
                    throw IOException("offline")
                }
                url.host == "recent-messages.robotty.de" -> url.pathSegments.last().let { channel ->
                    200 to """{"messages":["@id=old-$channel;tmi-sent-ts=1000;user-id=5 :friend!a@a PRIVMSG #$channel :old"]}"""
                }
                else -> 404 to ""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
        .build()

    private fun loginOf(token: String) = if (token.startsWith(LESH)) "lesh" else "other"

    /** Runs each request where it is made, so the test's clock covers it. */
    private class RightHere : AbstractExecutorService() {
        override fun execute(command: Runnable) = command.run()
        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private val store = MemoryStore()
    private val auth = AuthRepository(
        store,
        http,
        encrypt = { "enc:$it" },
        decrypt = { Decrypted.Plain(it.removePrefix("enc:")) },
        clearWebSession = {},
    )
    private val helix = HelixApi(http) { auth.freshToken() }.also { auth.helix = it }
    private val sockets = FakeWebSockets()
    private val irc = IrcConnection(sockets, scope, clock = { scope.currentTime })
    private val blocked = BlockedUsersRepository(
        helix,
        scope,
        files,
        mayKeep = { it == auth.account?.userId && it !in auth.removed.value },
        io = disk,
    )

    /** When each message somebody not blocked wrote was taken into the chat. */
    private val arrivedAt = mutableListOf<Long>()

    private val stats = object : ChatStats {
        override fun countReceived(channel: String) {
            arrivedAt += scope.currentTime
        }
        override fun countMention(by: TalkedTo?) = Unit
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>, at: Long) = Unit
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

    private val chat = run {
        val context = ContextWrapper(null)
        val thirdParty = ThirdPartyApi(http)
        val emotes = EmoteRepository(helix, thirdParty)
        val badges = BadgeRepository(helix, thirdParty, ChatterApi(http), supporterTitle = { "" }, contributorTitle = { "" })
        ChatRepository(
            context, irc, MessageBuilder(emotes, badges), emotes, badges, CheermoteRepository(helix),
            ChannelRepository(
                MemoryStore(
                    preferencesOf(
                        stringPreferencesKey("channels") to CHANNELS.joinToString(","),
                        stringPreferencesKey("last_channel") to CHANNELS.first(),
                    ),
                ),
                helix,
                scope,
            ),
            thirdParty, helix, auth, CommandExecutor(context, helix, auth, WhisperSender(context, helix, auth), blocked), notices,
            { _, _ -> null }, NoHoldNotices, ChatterRegistry(), blocked, stats,
            MutableStateFlow(emptyList()), MutableStateFlow(Settings()), emptyFlow(), scope, onWrote = { _, _ -> },
            worker = dispatcher, io = dispatcher,
        )
    }

    /** What AppContainer does for the chat and the block list as accounts come and go. */
    private val bound = object : AccountBound {
        override fun leave() = blocked.clear()
        override fun enter(userId: String?, loads: CoroutineScope) {
            chat.resync()
        }
        override fun loadFor(userId: String, loads: CoroutineScope) {
            if (!nobodyLoads) loads.launch { blocked.load(userId) }
        }
        override fun loggedOut() {
            chat.reset()
            blocked.clear()
        }
        override suspend fun forget(userIds: Set<String>) = blocked.forget(userIds)
        override suspend fun adoptOwnerless(userIds: List<String>) = Unit
    }
    private val lifecycle = AccountLifecycle(auth, ChatConnector(irc, auth.state), irc.state, bound, scope, clock = { scope.currentTime })

    /** The mentions that notify, by who wrote them. */
    private val notified = mutableListOf<String?>()

    private val joinedOn = mutableMapOf<String, FakeWebSockets.Socket>()

    /** When each channel's first history was in. */
    private val historyAt = mutableMapOf<String, Long>()

    private fun startApp(vararg stored: String) {
        if (stored.isNotEmpty()) runBlocking {
            store.updateData {
                preferencesOf(
                    stringPreferencesKey("accounts") to
                        AccountStore.encode(
                            stored.map { userId ->
                                StoredAccount(loginOf(userId), userId, "enc:$userId-1", refreshToken = "enc:r", expiresAt = Long.MAX_VALUE)
                            },
                        ),
                )
            }
        }
        chat.start()
        scope.launch { chat.mentionEvents.collect { notified += it.item.login } }
        scope.launch {
            var loading = emptySet<String>()
            chat.historyLoading.collect { now ->
                (loading - now).forEach { historyAt[it] = scope.currentTime }
                loading = now
            }
        }
        runBlocking { auth.restore() }
        lifecycle.start()
    }

    /**
     * What the user or Twitch does to the login. The app runs meanwhile, since both write the same
     * store, but its clock stands still.
     */
    private fun change(block: suspend () -> Unit) {
        val done = scope.async { block() }
        while (!done.isCompleted) {
            scope.runCurrent()
            Thread.sleep(1)
        }
        done.getCompleted()
    }

    /** Logs in with a token as Twitch hands it out, `<user id>-<number>`. */
    private fun logIn(token: String) = change { auth.addToken(token).getOrThrow() }

    @After
    fun stop() {
        scope.cancel()
        folder.delete()
    }

    private fun pass(ms: Long) {
        scope.advanceTimeBy(ms)
        scope.runCurrent()
    }

    /**
     * Everyone writes to both accounts, somebody nobody blocked last. On a new connection the
     * channel's ROOMSTATE comes first, as from Twitch: without its id a channel waits for that.
     */
    private fun everyoneWrites() = CHANNELS.forEachIndexed { i, channel ->
        val socket = sockets.opened.last()
        if (joinedOn.put(channel, socket) !== socket) socket.receive("@room-id=${100 + i} :tmi.twitch.tv ROOMSTATE #$channel\r\n")
        listOf("blockedbylesh", "blockedbyother", "friend").forEach { name ->
            socket.receive("@id=$name-$channel-${scope.currentTime};user-id=5 :$name!a@a PRIVMSG #$channel :hi @lesh @other\r\n")
        }
    }

    /**
     * [change] just happened and everyone writes before any time has passed. Expects the messages in
     * the chat [after] that, with mentions by [mentionedBy] only, and later ones without any wait.
     */
    private fun assertWaits(change: String, after: Long, mentionedBy: Set<String>) {
        scope.runCurrent()
        val changedAt = scope.currentTime
        val messages = CHANNELS.size * if (auth.account == null) EVERYONE else mentionedBy.size
        repeat(2) { round ->
            arrivedAt.clear()
            notified.clear()
            everyoneWrites()
            scope.runCurrent()
            if (round == 0) pass(after)
            assertEquals("$change, round $round", List(messages) { changedAt + after }, arrivedAt)
            assertEquals("$change, round $round", mentionedBy, notified.toSet())
        }
        // Past every limit: nothing is still waiting.
        pass(4_000)
        assertEquals(change, messages, arrivedAt.size)
    }

    /** The channel on screen has its history [at] that moment. The others may be asked for later, but wait no second time. */
    private fun assertHistoriesIn(at: Long) {
        pass(3_500)
        assertEquals("on screen", at, historyAt[CHANNELS.first()])
        // Three seconds after their JOIN, so the history service has what was written before it.
        CHANNELS.forEach { assertTrue("$it: ${historyAt[it]}", historyAt[it] in at..at + 3_500) }
    }

    private val seenByLesh = setOf<String>("blockedbyother", "friend")
    private val seenByOther = setOf<String>("blockedbylesh", "friend")

    @Test
    fun aStartWithAStoredLoginWaitsForTheReadOnly() {
        startApp(LESH)
        assertWaits("start", READ_MS, seenByLesh)
        assertHistoriesIn(READ_MS)
    }

    @Test
    fun aFirstLoginWaitsForTheReadOnlyEvenWithoutAFile() {
        files.delete(LESH)
        startApp()
        pass(1_000)
        logIn("$LESH-1")
        assertWaits("first login", READ_MS, seenByLesh + "blockedbylesh")
    }

    @Test
    fun eachSwitchBetweenAccountsWaitsForTheReadOnly() {
        startApp(LESH, OTHER)
        assertWaits("start", READ_MS, seenByLesh)
        change { auth.switchTo(OTHER) }
        assertWaits("switch", READ_MS, seenByOther)
        change { auth.switchTo(LESH) }
        assertWaits("switch back", READ_MS, seenByLesh)
    }

    /** The first account's read is still running when it is left, and again when it comes back. */
    @Test
    fun aSwitchThereAndBackDuringAReadWaitsForTheLastReadOnly() {
        startApp(LESH, OTHER)
        scope.runCurrent()
        pass(READ_MS / 2)
        change { auth.switchTo(OTHER) }
        scope.runCurrent()
        pass(READ_MS / 2)
        change { auth.switchTo(LESH) }
        assertWaits("there and back", READ_MS, seenByLesh)
    }

    @Test
    fun aSwitchNobodyNoticedInBetweenWaitsForNothing() {
        startApp(LESH, OTHER)
        assertWaits("start", READ_MS, seenByLesh)
        // Both before the lifecycle runs again: it never saw the other account.
        runBlocking {
            auth.switchTo(OTHER)
            auth.switchTo(LESH)
        }
        assertWaits("there and back at once", 0, seenByLesh)
    }

    @Test
    fun anEndedLoginThatComesBackWaitsForTheReadOnly() {
        startApp()
        logIn("$LESH-1")
        assertWaits("login", READ_MS, seenByLesh)
        refused += "$LESH-1"
        change { auth.refresh() }
        scope.runCurrent()
        assertNull(auth.account)

        logIn("$LESH-2")
        assertWaits("same account again", READ_MS, seenByLesh)
    }

    @Test
    fun anEndedLoginHandsOverToTheNextAccountAfterItsReadOnly() {
        startApp()
        logIn("$OTHER-1")
        logIn("$LESH-1")
        assertWaits("login", READ_MS, seenByLesh)
        refused += "$LESH-1"
        change { auth.refresh() }
        assertWaits("the other account took over", READ_MS, seenByOther)
    }

    @Test
    fun aLogoutEndsTheWaitAndTheNextLoginWaitsForItsOwnReadOnly() {
        startApp(LESH)
        scope.runCurrent()
        everyoneWrites()
        scope.runCurrent()
        assertEquals("waiting for the read", emptyList<Long>(), arrivedAt)
        change { lifecycle.logout() }
        pass(READ_MS)
        assertNull("deleted with the account", files.read(LESH))

        // At once, though the wait the logout left behind had time to run on.
        files.write(LESH, listOf(HelixBlockedUser("71", "blockedbylesh")))
        logIn("$LESH-2")
        assertWaits("login after a logout", READ_MS, seenByLesh)
    }

    @Test
    fun aGuestWaitsForNothing() {
        startApp()
        change { auth.continueAsGuest() }
        assertWaits("guest", 0, emptySet())
        logIn("$LESH-1")
        assertWaits("a guest logs in", READ_MS, seenByLesh)
        change { lifecycle.logout() }
        scope.runCurrent()
        change { auth.continueAsGuest() }
        assertWaits("guest again", 0, emptySet())
    }

    @Test
    fun removingTheActiveAccountWaitsForTheNextOnesReadOnly() {
        startApp(LESH, OTHER)
        assertWaits("start", READ_MS, seenByLesh)
        change { lifecycle.remove(LESH) }
        assertWaits("the other account took over", READ_MS, seenByOther)
        assertNull(files.read(LESH))
    }

    @Test
    fun removingAnotherAccountWaitsForNothing() {
        startApp(LESH, OTHER)
        assertWaits("start", READ_MS, seenByLesh)
        change { lifecycle.remove(OTHER) }
        assertWaits("removed", 0, seenByLesh)
    }

    @Test
    fun aRenewedTokenWaitsForNothing() {
        startApp(LESH)
        assertWaits("start", READ_MS, seenByLesh)
        change { auth.refresh() }
        assertEquals("1-renewed", auth.token)
        assertWaits("renewed by itself", 0, seenByLesh)
        logIn("$LESH-3")
        assertWaits("logged in once more", 0, seenByLesh)
    }

    @Test
    fun aReadThatNeverReturnsHoldsEverythingUpOnceForTwoSeconds() {
        readsHang = true
        startApp(LESH)
        scope.runCurrent()
        everyoneWrites()
        pass(1_500)
        everyoneWrites()
        pass(499)
        assertEquals(emptyList<Long>(), arrivedAt)
        assertEquals(emptyMap<String, Long>(), historyAt)

        pass(1)
        assertEquals("all of them at once", List(2 * CHANNELS.size * EVERYONE) { 2_000L }, arrivedAt)
        assertEquals("Twitch is asked for its list all the same", 1, blockListRequests)

        arrivedAt.clear()
        everyoneWrites()
        scope.runCurrent()
        assertEquals("no second wait", List(CHANNELS.size * EVERYONE) { 2_000L }, arrivedAt)
        pass(1_000)
        assertHistoriesIn(2_000)
    }

    /** Cannot happen as the app is wired. The chat's own limit is there so that a mistake costs seconds, not the chat. */
    @Test
    fun aListNobodyLoadsHoldsEverythingUpOnceForThreeSeconds() {
        nobodyLoads = true
        startApp(LESH)
        assertWaits("start", 3_000, seenByLesh + "blockedbylesh")
        assertHistoriesIn(3_000)
    }

    private companion object {
        const val LESH = "1"
        const val OTHER = "2"

        /** Those who write: one each account blocks, and a friend. */
        const val EVERYONE = 3

        /** How long the disk takes for anything. */
        const val READ_MS = 50L
        val CHANNELS = listOf("one", "two", "three")
    }
}
