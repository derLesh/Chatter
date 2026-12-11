package me.lesh.chatter.auth

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
        store, http,
        encrypt = { "enc:$it" },
        decrypt = { if (it.startsWith("enc:")) Decrypted.Plain(it.removePrefix("enc:")) else Decrypted.Lost },
        clearWebSession = {},
    ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }

    /** What [AccountBound] was told, in order. */
    private val told = Collections.synchronizedList(mutableListOf<String>())

    private val bound = object : AccountBound {
        override fun leave() {
            told += "leave"
        }

        override fun enter(userId: String?, loads: CoroutineScope) {
            told += "enter ${userId ?: "guest"}"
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
    fun aGuestLoadsWithoutAnAccount() = runBlocking {
        started()
        auth.continueAsGuest()

        assertEquals(listOf("logged out", "enter guest"), told)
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
