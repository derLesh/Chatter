package me.lesh.chatter.auth

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.irc.ChatConnector
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.MemoryStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * What an account loads and leaves behind as the real login moves through its states: logins,
 * renewed tokens, switches, guests, logouts and removed accounts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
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

        advanceTimeBy(50 * 60_000L - 1)
        assertFalse("not yet", renewedWithin(millis = 50))
        advanceTimeBy(2)
        assertTrue(renewedWithin(millis = 5_000))
        runCurrent()
        assertEquals(listOf("enter id-lesh"), told)
    }

    private companion object {
        val ACCOUNTS = stringPreferencesKey("accounts")
    }
}
