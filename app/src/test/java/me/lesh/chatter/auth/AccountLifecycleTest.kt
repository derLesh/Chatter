package me.lesh.chatter.auth

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import me.lesh.chatter.irc.ChatConnector
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.storage.KeepingStore
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.util.runCatchingCancellable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * What an account loads and leaves behind as the real login moves through its states: logins,
 * renewed tokens, switches, guests, logouts and removed accounts.
 */
class AccountLifecycleTest {
    private val store = MemoryStore()

    /** Tokens Twitch accepts; the account is the part before the dash, so `lesh-2` renews `lesh-1`. */
    private val valid = Collections.synchronizedSet(mutableSetOf<String>())

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = request.header("Authorization").orEmpty().substringAfter(' ')
        val (code, body) = when (request.url.encodedPath) {
            "/oauth2/validate" -> {
                val name = token.substringBefore('-')
                (if (token in valid) 200 else 401) to
                    """{"login":"$name","user_id":"id-$name","client_id":"","scopes":[],"expires_in":0}"""
            }
            "/oauth2/token" -> 200 to """{"access_token":"lesh-renewed","expires_in":14400}"""
            else -> 200 to """{"data":[]}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private val auth = AuthRepository(
        store,
        http,
        encrypt = { "enc:$it" },
        decrypt = { if (it.startsWith("enc:")) Decrypted.Plain(it.removePrefix("enc:")) else Decrypted.Lost },
        clearWebSession = {},
    ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }

    /** Each account's own load, in the order they started. */
    private val ownLoads = Collections.synchronizedList(mutableListOf<Pair<String, Job>>())

    /** What [AccountBound] was told, in order. */
    private val told = Collections.synchronizedList(mutableListOf<String>())
    private var cleanupSucceeds = true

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

        override suspend fun forget(userIds: Set<String>): Boolean {
            told += "forget ${userIds.sorted()}"
            return cleanupSucceeds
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
        assertTrue("the logout is followed", "logged out" in told)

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
    fun aFailedStrictRemovalRestoresOnlyTheConnectionItClosed() = runBlocking {
        val file = MemoryStore()
        val keeping = KeepingStore("auth", file, UnsavedChanges())
        val strictAuth = AuthRepository(
            keeping,
            http,
            encrypt = { "enc:$it" },
            decrypt = { if (it.startsWith("enc:")) Decrypted.Plain(it.removePrefix("enc:")) else Decrypted.Lost },
            clearWebSession = {},
            writeSaved = keeping::updateSaved,
        ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }
        val sockets = FakeWebSockets()
        val strictIrc = IrcConnection(sockets, ircScope, clock = { System.nanoTime() / 1_000_000 })
        val connector = ChatConnector(strictIrc, strictAuth.state)
        val strictLifecycle = AccountLifecycle(strictAuth, connector, strictIrc.state, bound, scope)
        strictAuth.restore()
        strictLifecycle.start()
        valid += "other-1"
        valid += "lesh-1"
        strictAuth.addToken("other-1").getOrThrow()
        strictAuth.addToken("lesh-1").getOrThrow()
        assertEquals(ConnectionState.Connecting, strictIrc.state.value)

        connector.closeByUser()
        assertEquals(ConnectionState.Disconnected, strictIrc.state.value)
        file.full = true

        assertTrue(runCatchingCancellable { strictLifecycle.remove("id-other") }.exceptionOrNull() is java.io.IOException)
        assertEquals("lesh-1", strictAuth.token)
        assertEquals(ConnectionState.Disconnected, strictIrc.state.value)

        assertTrue(runCatchingCancellable { strictLifecycle.remove("id-lesh") }.exceptionOrNull() is java.io.IOException)
        assertEquals("lesh-1", strictAuth.token)
        assertEquals(ConnectionState.Connecting, strictIrc.state.value)
    }

    @Test
    fun aFailedDeletionKeepsTheRemovalMarkerAndIsRetried() = runBlocking {
        val retry = CompletableDeferred<Unit>()
        val retries = mutableListOf<Long>()
        val retrying = AccountLifecycle(
            auth,
            ChatConnector(irc, auth.state),
            irc.state,
            bound,
            scope,
            retryDelay = { retries += it; retry.await() },
        )
        auth.restore()
        retrying.start()
        logIn("lesh-1")
        cleanupSucceeds = false

        retrying.remove("id-lesh")
        withTimeout(5_000) { auth.removed.first { it.isNotEmpty() } }
        withTimeout(5_000) { while (retries.isEmpty()) yield() }
        assertEquals(setOf("id-lesh"), auth.removed.value)
        assertEquals(listOf(30_000L), retries)

        cleanupSucceeds = true
        retry.complete(Unit)
        withTimeout(5_000) { auth.removed.first { it.isEmpty() } }
        assertEquals(listOf("forget [id-lesh]", "forget [id-lesh]"), told.filter { it.startsWith("forget") })
    }

    @Test
    fun loggingInAgainBeforeRetryCancelsTheDeletion() = runBlocking {
        val retry = CompletableDeferred<Unit>()
        val retrying = AccountLifecycle(
            auth,
            ChatConnector(irc, auth.state),
            irc.state,
            bound,
            scope,
            retryDelay = { retry.await() },
        )
        auth.restore()
        retrying.start()
        logIn("lesh-1")
        cleanupSucceeds = false
        retrying.remove("id-lesh")
        withTimeout(5_000) { auth.removed.first { it.isNotEmpty() } }

        logIn("lesh-2")
        cleanupSucceeds = true
        retry.complete(Unit)

        assertEquals("lesh-2", auth.token)
        assertEquals(emptySet<String>(), auth.removed.value)
        assertEquals(listOf("forget [id-lesh]"), told.filter { it.startsWith("forget") })
    }

    @Test
    fun loggingInDuringDeletionWaitsForTheOldDataToGo() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val open = CompletableDeferred<Unit>()
        val held = object : AccountBound by bound {
            override suspend fun forget(userIds: Set<String>): Boolean {
                entered.complete(Unit)
                open.await()
                return true
            }
        }
        val retrying = AccountLifecycle(auth, ChatConnector(irc, auth.state), irc.state, held, scope)
        auth.restore()
        retrying.start()
        logIn("lesh-1")
        retrying.remove("id-lesh")
        withTimeout(5_000) { entered.await() }

        val login = launch { logIn("lesh-2") }
        yield()
        assertTrue("re-login waits for the old deletion", login.isActive)
        assertEquals(null, auth.token)

        open.complete(Unit)
        withTimeout(5_000) { login.join() }
        assertEquals("lesh-2", auth.token)
        assertEquals(emptySet<String>(), auth.removed.value)
    }

    @Test
    fun theTokenIsRenewedShortlyBeforeItExpires() = runBlocking {
        val expiresAt = System.currentTimeMillis() + 10 * 60_000L + 1_500
        store.edit {
            it[ACCOUNTS] = AccountStore.encode(
                listOf(StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = expiresAt)),
            )
        }
        valid += "lesh-1"
        started()
        assertEquals("lesh-1", auth.token)

        withTimeout(5_000) { auth.state.first { (it as? AuthState.LoggedIn)?.account?.token == "lesh-renewed" } }
        // Let the renewal settle before looking at what the account was told.
        delay(50)
        assertEquals(listOf("enter id-lesh"), told)
    }

    private companion object {
        val ACCOUNTS = stringPreferencesKey("accounts")
    }
}
