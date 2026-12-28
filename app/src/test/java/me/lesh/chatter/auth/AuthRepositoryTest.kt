package me.lesh.chatter.auth

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.MemoryStore
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** What becomes of an account, and of what is stored for it, when its login ends. */
class AuthRepositoryTest {
    private val store = MemoryStore()

    /** Twitch's answer per token; null when it cannot be reached. Unknown tokens are refused. */
    private val validate = mutableMapOf<String, Int?>()
    private var refreshAnswer = 400
    private val revoked = mutableListOf<String>()

    /** While false, the keystore answers for nothing, as it can right after the phone started. */
    private var keystoreAnswers = true

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = request.header("Authorization").orEmpty().substringAfter(' ')
        val (code, body) = when (request.url.encodedPath) {
            "/oauth2/validate" -> {
                val code = if (token in validate) validate[token] ?: throw IOException("offline") else 401
                val name = token.substringBefore('-')
                code to """{"login":"$name","user_id":"id-$name","client_id":"${BuildConfig.TWITCH_CLIENT_ID}","scopes":[],"expires_in":0}"""
            }
            "/oauth2/revoke" -> {
                val form = request.body as FormBody
                revoked += (0 until form.size).first { form.name(it) == "token" }.let(form::value)
                200 to ""
            }
            "/oauth2/revoke" -> {
                val form = request.body as FormBody
                revoked += (0 until form.size).first { form.name(it) == "token" }.let(form::value)
                200 to ""
            }
            "/oauth2/token" -> refreshAnswer to """{"access_token":"lesh-renewed","expires_in":14400}"""
            "/helix/users" -> {
                val users = request.url.queryParameterValues("id").filterNotNull().map { it.removePrefix("id-") }.joinToString(",") {
                    """{"id":"id-$it","login":"$it","display_name":"$it","profile_image_url":"https://example.org/$it.png"}"""
                }
                200 to """{"data":[$users]}"""
            }
            else -> 200 to """{"data":[]}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private fun repository() = AuthRepository(
        store,
        http,
        encrypt = { "enc:$it" },
        decrypt = {
            when {
                !keystoreAnswers -> Decrypted.Unavailable
                it.startsWith("enc:") -> Decrypted.Plain(it.removePrefix("enc:"))
                else -> Decrypted.Lost
            }
        },
        clearWebSession = {},
    ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }

    /** Logged in to the accounts named before the dash of each token, the last one active. */
    private suspend fun loggedIn(vararg tokens: String): AuthRepository = repository().also { auth ->
        auth.restore()
        tokens.forEach {
            validate[it] = 200
            assertTrue(auth.addToken(it).isSuccess)
        }
    }

    /** What the next start of the app finds. */
    private suspend fun restarted() = repository().also { it.restore() }

    @Test
    fun aLoginTwitchEndedKeepsTheAccountsData() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-1"] = 401

        assertFalse(auth.refresh())
        assertEquals(AuthState.LoggedOut, auth.state.value)
        assertEquals(listOf("lesh"), auth.ended.value.map { it.login })
        assertTrue("the login screen says why it is back", auth.sessionExpired.value)

        val next = restarted()
        assertEquals(listOf("id-lesh"), next.knownUserIds.value)
        assertEquals(emptySet<String>(), next.removed.value)
        assertTrue(next.sessionExpired.value)
    }

    @Test
    fun anEndedLoginHandsOverToTheOtherAccount() = runBlocking {
        val auth = loggedIn("leshbot-1", "lesh-1")
        val told = mutableListOf<Pair<String, String?>>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            auth.loginEnded.collect { told += it.login to auth.account?.login }
        }
        validate["lesh-1"] = 401

        assertFalse(auth.refresh())
        assertEquals("leshbot", auth.account?.login)
        assertEquals(listOf("id-leshbot", "id-lesh"), auth.knownUserIds.value)
        assertEquals(emptySet<String>(), auth.removed.value)
        assertFalse("the login screen does not show", auth.sessionExpired.value)
        yield()
        assertEquals(listOf<Pair<String, String?>>("lesh" to "leshbot"), told)
        listening.cancel()
    }

    /** Ended in the background, the user is told when the app is opened, also after a restart. */
    @Test
    fun anEndedLoginIsToldOnce() = runBlocking {
        val auth = loggedIn("leshbot-1", "lesh-1")
        validate["lesh-1"] = 401
        auth.refresh()
        assertEquals(listOf(false), restarted().ended.value.map { it.seen })

        auth.markEndedSeen("id-lesh")
        assertEquals(listOf(true), restarted().ended.value.map { it.seen })
    }

    @Test
    fun loggingInAgainBringsTheAccountBack() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-1"] = 401
        auth.refresh()

        validate["lesh-2"] = 200
        assertTrue(auth.addToken("lesh-2").isSuccess)
        assertEquals("id-lesh", auth.account?.userId)
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)
        assertEquals(emptySet<String>(), auth.removed.value)
    }

    /** The link itself can start the app, while the keystore is still being asked. */
    @Test
    fun aLinkAnsweredBeforeTheAccountsAreReadKeepsThem() = runBlocking {
        loggedIn("lesh-1")
        val auth = repository()
        validate["leshbot-1"] = 200
        keystoreAnswers = false
        val restoring = launch(start = CoroutineStart.UNDISPATCHED) { auth.restore() }
        val yes = launch(start = CoroutineStart.UNDISPATCHED) { auth.addLinkedToken("leshbot-1") }
        val no = launch(start = CoroutineStart.UNDISPATCHED) { auth.discardLinkedToken("lesh-1") }
        keystoreAnswers = true
        joinAll(restoring, yes, no)

        assertTrue("lesh-1" !in revoked)
        assertTrue("id-lesh" in restarted().knownUserIds.value)
    }

    /** The login page closes as soon as the account is there, and its coroutines end with it. */
    @Test
    fun aLoginLoadsTheProfileEvenIfItsPageIsGone() = runBlocking {
        val auth = repository().also { it.restore() }
        validate["lesh-1"] = 200
        val page = launch { auth.addToken("lesh-1") }
        auth.state.first { it is AuthState.LoggedIn }
        page.cancelAndJoin()
        assertEquals("https://example.org/lesh.png", auth.account?.avatarUrl)
    }

    /** Chat can refuse a login that still works. */
    @Test
    fun aLoginTwitchStillAcceptsStays() = runBlocking {
        val auth = loggedIn("lesh-1")
        assertTrue(auth.refresh())
        assertEquals("lesh-1", auth.token)
    }

    @Test
    fun noAnswerIsNoRefusal() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-1"] = null
        assertTrue(auth.refresh())
        validate["lesh-1"] = 503
        assertTrue(auth.refresh())
        assertEquals("lesh-1", auth.token)
    }

    @Test
    fun aRefusedRefreshTokenEndsTheLoginOnlyWithTheTokenItself() = runBlocking {
        store.edit {
            it[ACCOUNTS] = AccountStore.encode(
                listOf(StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = Long.MAX_VALUE)),
            )
        }
        validate["lesh-1"] = 200
        val auth = restarted()
        assertTrue(auth.refresh())
        assertEquals("lesh-1", auth.token)

        refreshAnswer = 200
        assertTrue(auth.refresh())
        assertEquals("lesh-renewed", auth.token)

        refreshAnswer = 400
        assertFalse(auth.refresh())
        assertEquals(listOf("id-lesh"), auth.ended.value.map { it.userId })
    }

    @Test
    fun loggingOutHandsTheAccountsDataOverForDeletion() = runBlocking {
        val auth = loggedIn("leshbot-1", "lesh-1")
        auth.logout()
        assertEquals("leshbot", auth.account?.login)
        assertEquals(listOf("id-leshbot"), auth.knownUserIds.value)
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)

        // Ended in between, the app still has to delete it.
        val next = restarted()
        assertEquals(setOf("id-lesh"), next.removed.value)
        next.dataDeleted(setOf("id-lesh"))
        assertEquals(emptySet<String>(), restarted().removed.value)
    }

    @Test
    fun anEndedLoginCanBeRemoved() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-1"] = 401
        auth.refresh()

        auth.remove("id-lesh")
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)
        assertEquals(setOf("id-lesh"), auth.removed.value)
        assertEquals(emptyList<String>(), auth.knownUserIds.value)
        assertFalse(auth.sessionExpired.value)
    }

    @Test
    fun anUnreadableAccountListDeletesNothing() = runBlocking {
        store.edit { it[ACCOUNTS] = "[{\"login\":\"lesh\"" }
        val auth = restarted()
        assertEquals(AuthState.LoggedOut, auth.state.value)
        assertEquals(emptySet<String>(), auth.removed.value)

        // Not even with the login that follows.
        validate["leshbot-1"] = 200
        auth.addToken("leshbot-1")
        assertEquals(emptySet<String>(), auth.removed.value)
    }

    /** A lost key cannot be told from a login that ended: the user has to log in again. */
    @Test
    fun anAccountWhoseTokenIsLostCountsAsEnded() = runBlocking {
        store.edit { it[ACCOUNTS] = AccountStore.encode(listOf(StoredAccount("lesh", "id-lesh", "written with a lost key"))) }
        assertEquals(listOf("id-lesh"), restarted().ended.value.map { it.userId })
        assertEquals("stored, not found anew", listOf("id-lesh"), restarted().ended.value.map { it.userId })
    }

    /** Logged in to [token]'s account again while its stored login could not be read. */
    private suspend fun loggedInOverUnreadable(token: String): AuthRepository {
        keystoreAnswers = false
        val auth = restarted()
        assertEquals("set aside, not lost", listOf("id-lesh"), auth.knownUserIds.value)
        validate[token] = 200
        assertTrue(auth.addToken(token).isSuccess)
        keystoreAnswers = true
        return auth
    }

    @Test
    fun anAccountLoggedOutAfterTheKeystoreFailedStaysLoggedOut() = runBlocking {
        loggedIn("lesh-1")
        loggedInOverUnreadable("lesh-2").logout()

        assertEquals(AuthState.LoggedOut, restarted().state.value)
        assertEquals(setOf("lesh-1", "lesh-2"), revoked.toSet())
    }

    @Test
    fun theSameTokenPastedOverItsUnreadableEntryIsNotRevoked() = runBlocking {
        loggedIn("lesh-1")
        loggedInOverUnreadable("lesh-1")

        assertEquals("id-lesh", restarted().account?.userId)
        assertEquals(emptyList<String>(), revoked)
    }

    private companion object {
        val ACCOUNTS = stringPreferencesKey("accounts")
    }
}
