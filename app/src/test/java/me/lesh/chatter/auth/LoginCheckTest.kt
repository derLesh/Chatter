package me.lesh.chatter.auth

import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.irc.ChatConnector
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.FakeWebSockets
import me.lesh.chatter.testing.MemoryStore
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/** Twitch is asked about every login at start and every hour, whether or not the chat is connected. */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginCheckTest {
    /** What Twitch says about a token, 200 unless named here; [OFFLINE] is no answer at all. */
    private val answers = mutableMapOf<String, Int>()
    private var renewal = 200

    /** The tokens Twitch was asked about, in order. */
    private val asked = mutableListOf<String>()

    /** Runs while Twitch thinks about a token. */
    private var whileAsking: (token: String) -> Unit = {}

    private val http = OkHttpClient.Builder()
        .dispatcher(Dispatcher(RightHere()))
        .addInterceptor { chain ->
            val token = chain.request().header("Authorization").orEmpty().substringAfter(' ')
            val name = token.substringBefore('-')
            val (code, body) = when (chain.request().url.encodedPath) {
                "/oauth2/validate" -> {
                    asked += token
                    whileAsking(token)
                    val code = answers[token] ?: 200
                    if (code == OFFLINE) throw IOException("offline")
                    code to """{"login":"$name","user_id":"id-$name","client_id":"","scopes":[],"expires_in":0}"""
                }
                "/oauth2/token" -> renewal to """{"access_token":"renewed-1","refresh_token":"r2","expires_in":14400}"""
                else -> 200 to """{"data":[]}"""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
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

    private val bound = object : AccountBound {
        override fun leave() = Unit
        override fun enter(userId: String?, loads: CoroutineScope) = Unit
        override fun loadFor(userId: String, loads: CoroutineScope) = Unit
        override fun loggedOut() = Unit
        override suspend fun forget(userIds: Set<String>) = Unit
        override suspend fun adoptOwnerless(userIds: List<String>) = Unit
    }

    private val sockets = FakeWebSockets()
    private lateinit var auth: AuthRepository
    private lateinit var irc: IrcConnection

    /** How long the phone slept: time that passes while every wait stands still. */
    private var slept = 0L

    /** The app starts with these accounts stored; the first one is active. */
    private suspend fun TestScope.start(vararg tokens: String, refreshToken: String? = null, expiresAt: Long = Long.MAX_VALUE) {
        val accounts = tokens.map {
            val name = it.substringBefore('-')
            StoredAccount(name, "id-$name", "enc:$it", refreshToken?.let { r -> "enc:$r" }, expiresAt = expiresAt, scopes = emptyList())
        }
        auth = AuthRepository(
            MemoryStore(preferencesOf(stringPreferencesKey("accounts") to AccountStore.encode(accounts))),
            http,
            encrypt = { "enc:$it" },
            decrypt = { Decrypted.Plain(it.removePrefix("enc:")) },
            clearWebSession = {},
        ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }
        irc = IrcConnection(sockets, backgroundScope, clock = { currentTime })
        auth.restore()
        AccountLifecycle(
            auth,
            ChatConnector(irc, auth.state),
            irc.state,
            bound,
            backgroundScope,
            elapsed = { currentTime + slept },
        ).start()
        runCurrent()
    }

    /** Storing an ended login takes a real thread, which the test's clock does not wait for. */
    private fun TestScope.eventually(what: String, condition: () -> Boolean) {
        repeat(5_000) {
            runCurrent()
            if (condition()) return
            Thread.sleep(1)
        }
        throw AssertionError(what)
    }

    private fun TestScope.pass(minutes: Int) {
        advanceTimeBy(minutes * MINUTE)
        runCurrent()
    }

    private fun loggedIn() = auth.accounts.value.map { it.login }

    @Test
    fun everyLoginIsAskedAboutAtStartAndEveryHour() = runTest {
        start("lesh-1", "other-1")
        assertEquals(listOf("lesh-1", "other-1"), asked)

        pass(minutes = 55)
        assertEquals("not before the hour is over", 2, asked.size)
        pass(minutes = 15)
        assertEquals(listOf("lesh-1", "other-1", "lesh-1", "other-1"), asked)
        pass(minutes = 24 * 60 - 70)
        assertTrue("about hourly, but ${asked.size} times in a day", asked.size in 2 * 20..2 * 25)
        assertEquals(listOf("lesh", "other"), loggedIn())
    }

    @Test
    fun aLoginDisconnectedOnTwitchEndsWhileTheChatStaysConnected() = runTest {
        start("lesh-1")
        val socket = sockets.opened.single()
        socket.receive(":tmi.twitch.tv 001 lesh :Welcome, GLHF!\r\n")
        runCurrent()
        assertEquals(ConnectionState.Connected, irc.state.value)

        answers["lesh-1"] = 401
        repeat(7) {
            pass(minutes = 10)
            // Twitch's chat goes on as if nothing had happened.
            sockets.opened.last().receive("PING :tmi.twitch.tv\r\n")
        }

        eventually("still logged in") { auth.state.value == AuthState.LoggedOut }
        assertEquals(listOf("lesh"), auth.ended.value.map { it.login })
        assertEquals("the account's data stays", emptySet<String>(), auth.removed.value)
        eventually("the chat is still open") { irc.state.value == ConnectionState.Disconnected }
    }

    @Test
    fun anotherAccountThanTheActiveOneEndsToo() = runTest {
        start("lesh-1", "other-1")
        answers["other-1"] = 401
        pass(minutes = 70)

        eventually("still logged in") { auth.ended.value.map { it.login } == listOf("other") }
        assertEquals(listOf("lesh"), loggedIn())
        assertEquals("lesh", auth.account?.login)
    }

    @Test
    fun noAnswerKeepsTheLoginAndIsAskedAgainAfterAWhile() = runTest {
        for (failure in listOf(OFFLINE, 500, 503, 429)) {
            answers["lesh-1"] = failure
            asked.clear()
            start("lesh-1")
            assertEquals("asked once", 1, asked.size)
            pass(minutes = 60)
            assertTrue("$failure: asked ${asked.size} times in an hour", asked.size in 3..13)
            assertEquals("$failure is no refusal", listOf("lesh"), loggedIn())

            answers["lesh-1"] = 401
            pass(minutes = 15)
            eventually("$failure: still logged in") { loggedIn().isEmpty() }
        }
    }

    @Test
    fun aPhoneThatSleptAsksSoonAfterItWakes() = runTest {
        start("lesh-1")
        asked.clear()
        slept = 8 * 60 * MINUTE
        pass(minutes = 10)
        assertEquals(listOf("lesh-1"), asked)
    }

    @Test
    fun aTokenReplacedWhileAskingEndsNothing() = runTest {
        start("lesh-1", "other-1")
        answers["lesh-1"] = 401
        whileAsking = { token ->
            // The user logs in again right then.
            if (token == "lesh-1") {
                whileAsking = {}
                kotlinx.coroutines.runBlocking { auth.addToken("lesh-2").getOrThrow() }
            }
        }
        pass(minutes = 70)

        assertEquals(listOf("lesh-2", "other-1"), auth.accounts.value.map { it.token })
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)
    }

    @Test
    fun aRefusedLoginThatCanBeRenewedIsRenewedAlsoForAnotherAccount() = runTest {
        start("lesh-1", "other-1", refreshToken = "r")
        answers["other-1"] = 401
        pass(minutes = 70)

        eventually("not renewed") { auth.accounts.value.map { it.token } == listOf("lesh-1", "renewed-1") }
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)
    }

    /** Each renewal risks the login, so one that nobody uses is not renewed whenever it has run out. */
    @Test
    fun aLoginThatRanOutAndRenewsItselfIsLeftAlone() = runTest {
        answers["lesh-1"] = 401
        answers["other-1"] = 401
        start("lesh-1", "other-1", refreshToken = "r", expiresAt = System.currentTimeMillis() - MINUTE)
        eventually("the active one is renewed") { auth.token == "renewed-1" }
        asked.clear()

        pass(minutes = 24 * 60)
        assertTrue("asked about ${asked.toSet()}", "other-1" !in asked && "renewed-1" in asked)
        assertEquals(listOf("renewed-1", "other-1"), auth.accounts.value.map { it.token })
    }

    @Test
    fun aRenewalWithoutAnAnswerKeepsTheLoginAndOneTwitchRefusesEndsIt() = runTest {
        start("lesh-1", "other-1", refreshToken = "r")
        answers["other-1"] = 401
        renewal = 503
        pass(minutes = 70)
        assertEquals(listOf("lesh", "other"), loggedIn())

        renewal = 400
        pass(minutes = 10)
        eventually("still logged in") { loggedIn() == listOf("lesh") }
        assertEquals(listOf("other"), auth.ended.value.map { it.login })
    }

    private companion object {
        const val OFFLINE = 0
        const val MINUTE = 60_000L
    }
}
