package me.lesh.chatter.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import me.lesh.chatter.irc.ChatConnector
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.MemoryStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * What an account loads and leaves behind as the real login moves through its states: logins,
 * renewed tokens, switches, guests, logouts and removed accounts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountLifecycleTest {
    private val store = MemoryStore()
    private var slowStore = false

    /** Tokens Twitch accepts; the account is the part before the dash, so `lesh-2` renews `lesh-1`. */
    private val valid = Collections.synchronizedSet(mutableSetOf<String>())

    /** The refresh tokens Twitch was sent, and how it answers them. */
    private val renewals = Collections.synchronizedList(mutableListOf<String>())
    private var renewalAnswer = 200
    private var onRenewal: () -> Unit = {}

    /** How often Twitch was asked about a token. */
    @Volatile private var checks = 0

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = request.header("Authorization").orEmpty().substringAfter(' ')
        val (code, body) = when (request.url.encodedPath) {
            "/oauth2/validate" -> {
                checks++
                val name = token.substringBefore('-')
                (if (token in valid) 200 else 401) to
                    """{"login":"$name","user_id":"id-$name","client_id":"","scopes":[],"expires_in":0}"""
            }
            "/oauth2/token" -> {
                val form = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                renewals += form.substringAfter("refresh_token=").substringBefore('&')
                onRenewal()
                renewalAnswer to """{"access_token":"lesh-renewed","expires_in":14400}"""
            }
            else -> 200 to """{"data":[]}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private val auth = AuthRepository(
        object : DataStore<Preferences> by store {
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                if (slowStore) delay(5)
                return store.updateData(transform)
            }
        },
        http,
        encrypt = { "enc:$it" },
        decrypt = { if (it.startsWith("enc:")) Decrypted.Plain(it.removePrefix("enc:")) else Decrypted.Lost },
        clearWebSession = {},
    ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }

    /** Each account's own load, in the order they started. */
    private val ownLoads = Collections.synchronizedList(mutableListOf<Pair<String, Job>>())

    /** What [AccountBound] was told, in order. */
    private val told = Collections.synchronizedList(mutableListOf<String>())

    private val bound = object : AccountBound {
        override fun leave() {
            told += "leave"
        }

        override fun enter(userId: String?, loads: CoroutineScope) {
            told += "enter ${userId ?: "guest"}"
        }

        override fun loadFor(userId: String, loads: CoroutineScope) {
            // An answer that never comes, so only the lifecycle ends it.
            ownLoads += userId to loads.launch { awaitCancellation() }
        }

        override fun loggedOut() {
            told += "logged out"
        }

        override suspend fun forget(userIds: Set<String>) {
            told += "forget ${userIds.sorted()}"
        }

        override suspend fun adoptOwnerless(userIds: List<String>) = Unit
    }

    // Unconfined: the lifecycle has taken in each login by the time the call that made it returns.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val ircScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val irc = IrcConnection(FakeWebSockets(), ircScope, clock = { System.nanoTime() / 1_000_000 })
    private val lifecycle = AccountLifecycle(auth, ChatConnector(irc, auth.state), irc.state, bound, scope)

    @After
    fun stop() {
        scope.cancel()
        ircScope.cancel()
    }

    private suspend fun started() {
        auth.restore()
        lifecycle.start()
    }

    private suspend fun logIn(token: String) {
        valid += token
        auth.addToken(token).getOrThrow()
    }

    /** Twitch answers on a thread of its own. Suspending for it would let the test's clock run on. */
    private fun TestScope.renewedWithin(millis: Int): Boolean {
        repeat(millis) {
            runCurrent()
            if (auth.token == "lesh-renewed") return true
            Thread.sleep(1)
        }
        return false
    }

    @Test
    fun aRenewedTokenKeepsWhatTheAccountLoaded() = runBlocking {
        started()
        logIn("lesh-1")
        logIn("lesh-2")

        assertEquals("lesh-2", auth.token)
        assertEquals(listOf("logged out", "enter id-lesh"), told)
    }

    @Test
    fun anotherAccountReplacesWhatThePreviousOneLoaded() = runBlocking {
        started()
        logIn("lesh-1")
        logIn("other-1")
        auth.switchTo("id-lesh")

        assertEquals(listOf("logged out", "enter id-lesh", "leave", "enter id-other", "leave", "enter id-lesh"), told)
    }

    @Test
    fun anAccountsOwnLoadsEndWithItsTurnButNotWithItsToken() = runBlocking {
        started()
        logIn("lesh-1")
        val first = ownLoads.single().second

        logIn("lesh-2")
        assertTrue("a renewed token keeps the load", first.isActive)
        assertEquals(1, ownLoads.size)

        logIn("other-1")
        assertTrue("the next account ends it", first.isCancelled)
        val (owner, second) = ownLoads.last()
        assertEquals("id-other", owner)
        assertTrue(second.isActive)

        lifecycle.logout()
        lifecycle.logout()
        assertTrue("the logout ends it", ownLoads.all { it.second.isCancelled })
        assertEquals("logged out", told.last())

        // The login is still followed afterwards.
        logIn("lesh-3")
        assertEquals("id-lesh", ownLoads.last().first)
        assertTrue(ownLoads.last().second.isActive)
    }

    @Test
    fun aFailingLoadLeavesTheLoginFollowed() = runBlocking {
        val failing = object : AccountBound by bound {
            override fun loadFor(userId: String, loads: CoroutineScope) {
                loads.launch { throw IllegalStateException("broken") }
                bound.loadFor(userId, loads)
            }
        }
        val quiet = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        try {
            AccountLifecycle(auth, ChatConnector(irc, auth.state), irc.state, failing, quiet).also {
                auth.restore()
                it.start()
            }
            logIn("lesh-1")
            assertTrue("the other load goes on", ownLoads.single().second.isActive)
            logIn("other-1")
            assertEquals(listOf("logged out", "enter id-lesh", "leave", "enter id-other"), told)
        } finally {
            quiet.cancel()
        }
    }

    @Test
    fun aGuestLoadsWithoutAnAccount() = runBlocking {
        started()
        auth.continueAsGuest()

        assertEquals(listOf("logged out", "enter guest"), told)
        assertEquals(emptyList<Pair<String, Job>>(), ownLoads)
    }

    @Test
    fun loggingOutHandsOverToTheNextAccountAndDeletesTheData() = runBlocking {
        started()
        logIn("other-1")
        logIn("lesh-1")
        told.clear()

        lifecycle.logout()
        assertEquals("id-other", auth.account?.userId)
        lifecycle.logout()

        // Deleting runs beside the takeover, so only each one's own order is certain.
        assertEquals(listOf("leave", "enter id-other", "logged out"), told.filterNot { it.startsWith("forget") })
        assertEquals(listOf("forget [id-lesh]", "forget [id-other]"), told.filter { it.startsWith("forget") })
        assertEquals(emptySet<String>(), auth.removed.value)
    }

    @Test
    fun anAccountThatIsNotActiveCanBeRemoved() = runBlocking {
        started()
        logIn("other-1")
        logIn("lesh-1")
        told.clear()

        lifecycle.remove("id-other")

        assertEquals("id-lesh", auth.account?.userId)
        assertEquals(listOf("forget [id-other]"), told)
    }

    @Test
    fun theTokenIsRenewedShortlyBeforeItExpires() = runTest {
        val start = System.currentTimeMillis()
        store.edit {
            it[ACCOUNTS] = AccountStore.encode(
                listOf(StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = start + 60 * 60_000L)),
            )
        }
        valid += "lesh-1"
        auth.restore()
        AccountLifecycle(auth, ChatConnector(irc, auth.state), irc.state, bound, backgroundScope, clock = { start + testScheduler.currentTime }).start()

        // Not connected here, so ten minutes ahead.
        advanceTimeBy(50 * 60_000L - 1)
        assertFalse("not yet", renewedWithin(millis = 50))
        advanceTimeBy(2)
        assertTrue(renewedWithin(millis = 5_000))
        runCurrent()
        assertEquals(listOf("enter id-lesh"), told)
    }

    private suspend fun store(vararg accounts: StoredAccount) =
        store.edit { it[ACCOUNTS] = AccountStore.encode(accounts.toList()) }

    /** Lets Twitch answer, which happens on a thread of its own, without the test's clock running on. */
    private fun TestScope.waitFor(what: String, happened: () -> Boolean) {
        repeat(5_000) {
            runCurrent()
            if (happened()) return
            Thread.sleep(1)
        }
        throw AssertionError("$what did not happen")
    }

    private fun TestScope.takeInTheAnswer() = repeat(100) {
        runCurrent()
        Thread.sleep(1)
    }

    private fun TestScope.startAt(start: Long, connection: MutableStateFlow<ConnectionState> = MutableStateFlow(ConnectionState.Connected)) =
        AccountLifecycle(auth, ChatConnector(irc, auth.state), connection, bound, backgroundScope, clock = { start + testScheduler.currentTime }).start()

    @Test
    fun anAccountNotInUseIsRenewedToo() = runTest {
        val start = System.currentTimeMillis()
        val day = 24 * 60 * 60_000L
        store(
            StoredAccount("lesh", "id-lesh", "enc:lesh-1", expiresAt = Long.MAX_VALUE),
            StoredAccount("other", "id-other", "enc:other-1", refreshToken = "enc:r-other", renewedAt = start, expiresAt = start + 4 * 60 * 60_000L),
        )
        valid += listOf("lesh-1", "other-1")
        auth.restore()
        startAt(start)

        advanceTimeBy(7 * day - 1)
        runCurrent()
        assertEquals("its own time has not come", emptyList<String>(), renewals)
        advanceTimeBy(2)
        waitFor("the renewal") { auth.accounts.value.any { it.userId == "id-other" && it.token == "lesh-renewed" } }
        assertEquals(listOf("r-other"), renewals)
        assertEquals("the active account stays", "id-lesh", auth.account?.userId)
    }

    @Test
    fun aFailedRenewalIsTriedAgainLessAndLessOften() = runTest {
        val start = System.currentTimeMillis()
        store(StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = start + 60 * 60_000L))
        valid += "lesh-1"
        renewalAnswer = 503
        auth.restore()
        startAt(start)

        advanceTimeBy(30 * 60_000L + 1)
        waitFor("the first try") { renewals.size == 1 }
        takeInTheAnswer()
        advanceTimeBy(29_000)
        assertEquals(1, renewals.size)
        advanceTimeBy(2_000)
        waitFor("the second try") { renewals.size == 2 }
        takeInTheAnswer()
        renewalAnswer = 200
        advanceTimeBy(61_000)
        waitFor("the renewal") { auth.token == "lesh-renewed" }
        assertEquals(3, renewals.size)
    }

    @Test
    fun withoutConnectionTheRenewalWaits() = runTest {
        val start = System.currentTimeMillis()
        val connection = MutableStateFlow(ConnectionState.Connecting)
        store(StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = start + 60 * 60_000L))
        valid += "lesh-1"
        auth.restore()
        startAt(start, connection)

        advanceTimeBy(45 * 60_000L)
        assertEquals(emptyList<String>(), renewals)
        connection.value = ConnectionState.Connected
        waitFor("the renewal") { auth.token == "lesh-renewed" }
    }

    @Test
    fun withoutANetworkNothingIsTried() = runTest {
        val start = System.currentTimeMillis()
        val connection = MutableStateFlow(ConnectionState.WaitingForNetwork)
        store(StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = start + 60 * 60_000L))
        auth.restore()
        val before = checks
        startAt(start, connection)

        advanceTimeBy(8 * 60 * 60_000L)
        assertEquals(before, checks)
        connection.value = ConnectionState.Connecting
        waitFor("the renewal at once") { auth.token == "lesh-renewed" }
    }

    /** A renewal outlives what cancels the round it is part of, here the network going. */
    @Test
    fun aRoundThatIsCancelledRenewsNoOtherAccount() = runTest {
        val start = System.currentTimeMillis()
        val connection = MutableStateFlow(ConnectionState.Connected)
        store(
            StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = start + 20 * 60_000L),
            StoredAccount("other", "id-other", "enc:other-1", refreshToken = "enc:s", expiresAt = start + 20 * 60_000L),
        )
        auth.restore()
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        onRenewal = {
            asked.countDown()
            answer.await(10, TimeUnit.SECONDS)
        }
        startAt(start, connection)
        waitFor("the request") { asked.count == 0L }
        connection.value = ConnectionState.WaitingForNetwork
        runCurrent()
        answer.countDown()
        waitFor("the first renewal") { auth.token == "lesh-renewed" }
        takeInTheAnswer()
        assertEquals(listOf("r"), renewals)
    }

    /** Nothing else would notice while another account is in use. */
    @Test
    fun aLoginNotInUseEndsWhenItsTimeIsOver() = runTest {
        val start = System.currentTimeMillis()
        store(
            StoredAccount("lesh", "id-lesh", "enc:lesh-1", expiresAt = Long.MAX_VALUE),
            StoredAccount("other", "id-other", "enc:other-1", expiresAt = start + 60_000L),
        )
        valid += "lesh-1"
        auth.restore()
        startAt(start)
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)

        advanceTimeBy(60_001)
        waitFor("the end") { auth.ended.value.map { it.login } == listOf("other") }
        assertEquals("id-lesh", auth.account?.userId)
    }

    /** Ending it changes the accounts, on which the check that found it over starts anew. */
    @Test
    fun theActiveLoginEndsCompletelyWhenItsTimeIsOver() = runBlocking {
        slowStore = true
        store(
            StoredAccount("lesh", "id-lesh", "enc:lesh-1", expiresAt = System.currentTimeMillis() + 200),
            StoredAccount("other", "id-other", "enc:other-1", expiresAt = Long.MAX_VALUE),
        )
        valid += listOf("lesh-1", "other-1")
        auth.restore()
        val told = async(start = CoroutineStart.UNDISPATCHED) { auth.loginEnded.first() }
        valid -= "lesh-1"
        AccountLifecycle(auth, ChatConnector(irc, auth.state), MutableStateFlow(ConnectionState.Connected), bound, ircScope).start()

        assertEquals("lesh", withTimeout(5_000) { told.await() }.login)
        assertEquals("the next account took over", "id-other", auth.account?.userId)
        assertEquals("stored", listOf("other"), AccountStore.decode(store.data.first()[ACCOUNTS]).map { it.login })
    }

    private companion object {
        val ACCOUNTS = stringPreferencesKey("accounts")
    }
}
