package me.lesh.chatter.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.MemoryStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.URLDecoder
import java.util.Collections

/**
 * The login that renews itself, against a Twitch that treats refresh tokens like the real one did
 * when tried on 2026-12-29: each works once, and a second use also ends the tokens given out for the
 * first. Tokens are named `<login>-<family>-<number>`, a refresh token with an `r` in front.
 */
class TwitchCodeLoginTest {
    private val accepted: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val usedRefreshTokens: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val tokenRequests: MutableList<Map<String, String>> = Collections.synchronizedList(mutableListOf())
    private val revoked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var families = 0

    /** Whom the login page logs in, and what becomes of Twitch's next answer about tokens. */
    private var user = "lesh"
    private var beforeAnswer: () -> Unit = {}
    private var serverError = false

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = request.header("Authorization").orEmpty().substringAfter(' ')
        val form = Buffer().also { request.body?.writeTo(it) }.readUtf8().split('&').filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val (code, body) = when (request.url.encodedPath) {
            "/oauth2/validate" -> validate(token)
            "/oauth2/token" -> {
                tokenRequests += form
                if (serverError) 503 to "" else tokens(form).also { beforeAnswer() }
            }
            "/oauth2/revoke" -> {
                revoked += form.getValue("token")
                200 to ""
            }
            else -> 200 to """{"data":[]}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private fun validate(token: String): Pair<Int, String> {
        val name = token.substringBefore('-')
        return if (token in accepted) 200 to """{"login":"$name","user_id":"id-$name","scopes":["chat:read"],"expires_in":14400}"""
        else 401 to """{"status":401,"message":"invalid access token"}"""
    }

    private fun tokens(form: Map<String, String>): Pair<Int, String> {
        if (form["grant_type"] == "authorization_code") return newTokens("$user-${++families}-1")
        val used = form.getValue("refresh_token").removePrefix("r")
        val family = used.substringBeforeLast('-')
        if (!usedRefreshTokens.add(used)) {
            accepted.removeAll { it.startsWith("$family-") }
            return 400 to """{"status":400,"message":"Invalid refresh token"}"""
        }
        return newTokens("$family-${used.substringAfterLast('-').toInt() + 1}")
    }

    private fun newTokens(token: String): Pair<Int, String> {
        accepted += token
        return 200 to """{"access_token":"$token","refresh_token":"r$token","expires_in":14400,"scope":["chat:read"],"token_type":"bearer"}"""
    }

    private val store = MemoryStore()

    private fun repository(http: OkHttpClient = this.http) = AuthRepository(
        store,
        http,
        encrypt = { "enc:$it" },
        decrypt = { Decrypted.Plain(it.removePrefix("enc:")) },
        clearWebSession = { sessionsCleared++ },
    ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }

    private var sessionsCleared = 0
    private val auth = repository()

    private suspend fun answer(page: TwitchLoginPage) =
        auth.handleRedirect("http://localhost/?code=c0de&scope=chat%3Aread&state=${LoginUrls.stateOf(page.url)}", page)!!

    private suspend fun logIn(name: String) {
        user = name
        answer(auth.addAccountPage()).getOrThrow()
    }

    private suspend fun logInWithPastedToken(name: String) {
        accepted += "$name-0-1"
        auth.addToken("$name-0-1").getOrThrow()
    }

    private fun account(name: String) = auth.accounts.value.first { it.login == name }

    @Test
    fun theCodeBecomesALoginThatRenewsItself() = runBlocking {
        val page = auth.loginPage()
        answer(page).getOrThrow()

        val asked = tokenRequests.single()
        assertEquals("authorization_code", asked["grant_type"])
        assertEquals("c0de", asked["code"])
        assertEquals(page.verifier, asked["code_verifier"])
        assertEquals("http://localhost", asked["redirect_uri"])
        assertFalse("client_secret" in asked)
        val account = auth.account!!
        assertEquals("lesh-1-1" to "rlesh-1-1", account.token to account.refreshToken)
        assertTrue(account.renewsItself)

        val restarted = repository().also { it.restore() }
        assertEquals("stored with the login", account.copy(displayName = ""), restarted.account?.copy(displayName = ""))
    }

    @Test
    fun anAnswerToAnotherPageOrWithoutACodeLogsNobodyIn() = runBlocking {
        val page = auth.loginPage()
        val state = LoginUrls.stateOf(page.url)
        assertTrue(auth.handleRedirect("http://localhost/?code=c0de&state=other", page)!!.isFailure)
        assertTrue(auth.handleRedirect("http://localhost/?state=$state", page)!!.isFailure)
        assertTrue(auth.handleRedirect("http://localhost/#access_token=lesh-0-1&state=$state", page)!!.isFailure)
        assertEquals(
            "The user denied you access",
            auth.handleRedirect("http://localhost/?error=access_denied&error_description=The+user+denied+you+access&state=$state", page)!!
                .exceptionOrNull()!!.message,
        )
        assertEquals(null, auth.handleRedirect("https://www.twitch.tv/?code=c0de&state=$state", page))
        assertEquals(emptyList<Any>(), tokenRequests)
        assertEquals(null, auth.account)
    }

    /** Done once Twitch was asked, which leaves time to cancel before it answers. */
    private fun twitchTakesItsTime() = CompletableDeferred<Unit>().also { asked ->
        beforeAnswer = { asked.complete(Unit); Thread.sleep(100) }
    }

    /** Turning the phone ends the page's coroutine while Twitch answers. */
    @Test
    fun aLoginGoesThroughWhenThePhoneTurnsMeanwhile() = runBlocking {
        val asked = twitchTakesItsTime()
        val login = launch(Dispatchers.Default) { answer(auth.loginPage()) }
        asked.await()
        login.cancelAndJoin()
        assertEquals("lesh", auth.account?.login)
    }

    @Test
    fun everyAccountCanBeRenewedNotOnlyTheActiveOne() = runBlocking {
        logIn("other")
        logIn("lesh")
        assertTrue(auth.refresh(account("other")))

        assertEquals("other-1-2" to "rother-1-2", account("other").let { it.token to it.refreshToken })
        assertEquals("lesh", auth.account?.login)
        assertEquals("lesh-2-1", auth.token)
    }

    /** The chat, a request and the clock can all want the same renewal. */
    @Test
    fun aRefreshTokenIsUsedOnceHoweverManyAsk() = runBlocking {
        logIn("lesh")
        val before = auth.account
        List(5) { async(Dispatchers.Default) { auth.refresh(before) } }.forEach { assertTrue(it.await()) }
        assertEquals(1, tokenRequests.count { it["grant_type"] == "refresh_token" })
        assertEquals("lesh-1-2", auth.token)
    }

    @Test
    fun aRenewalOutlivesTheScreenThatAskedForIt() = runBlocking {
        logIn("lesh")
        val asked = twitchTakesItsTime()
        val screen = launch(Dispatchers.Default) { auth.refresh() }
        asked.await()
        screen.cancelAndJoin()
        assertEquals("lesh-1-2" to "rlesh-1-2", auth.account?.let { it.token to it.refreshToken })
    }

    /** Without network nothing reaches Twitch, so the refresh token is as good as before. */
    @Test
    fun aRenewalWithoutNetworkIsMadeUpForLater() = runBlocking {
        logIn("lesh")
        val before = auth.account
        val offline = repository(OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build())
        offline.restore()
        assertTrue("still logged in", offline.refresh())
        assertEquals(before?.token, offline.token)
        assertEquals("nothing was sent", 1, tokenRequests.size)

        assertTrue(auth.refresh())
        assertEquals("lesh-1-2", auth.token)
    }

    /** The one way a bad network can cost the login: then it ends in the open, with its data kept. */
    @Test
    fun aLostAnswerEndsTheLoginOnTheNextTry() = runBlocking {
        logIn("other")
        logIn("lesh")
        beforeAnswer = { beforeAnswer = {}; throw IOException("connection reset") }
        assertTrue("not over yet", auth.refresh())
        assertEquals("lesh-2-1", auth.token)
        assertEquals("not sent again by itself", 1, tokenRequests.count { it["grant_type"] == "refresh_token" })

        assertFalse(auth.refresh())
        assertEquals(listOf("lesh"), auth.ended.value.map { it.login })
        assertEquals("other", auth.account?.login)
        assertEquals("the other account goes on", "other-1-1", auth.token)
    }

    @Test
    fun aServerErrorKeepsTheLogin() = runBlocking {
        logIn("lesh")
        serverError = true
        assertTrue(auth.refresh())
        assertEquals("lesh-1-1", auth.token)
    }

    @Test
    fun loggingInAgainKeepsTheActiveAccount() = runBlocking {
        logInWithPastedToken("lesh")
        logIn("other")
        assertFalse(account("lesh").renewsItself)

        user = "lesh"
        answer(auth.logInAgainPage("id-lesh")).getOrThrow()
        assertTrue(account("lesh").renewsItself)
        assertEquals("other", auth.account?.login)
        assertEquals("in its old place", listOf("lesh", "other"), auth.accounts.value.map { it.login })
        assertTrue("the old token is given back", "lesh-0-1" in revoked)
    }

    @Test
    fun loggingInAgainAsSomebodyElseChangesNothing() = runBlocking {
        logInWithPastedToken("lesh")
        logIn("other")
        val before = auth.accounts.value
        val cleared = sessionsCleared

        user = "third"
        val failure = answer(auth.logInAgainPage("id-lesh")).exceptionOrNull() as WrongAccountException
        assertEquals("third" to "lesh", failure.loggedInAs to failure.wanted)
        assertEquals(before, auth.accounts.value)
        assertEquals("other", auth.account?.login)
        assertEquals(listOf("third-2-1", "rthird-2-1"), revoked)
        assertEquals("the next try starts at Twitch's login", cleared + 1, sessionsCleared)
    }

    /** Twitch's page goes straight through as whoever logged in there last. */
    @Test
    fun loggingInAgainUsesTwitchsSessionOnlyForItsOwnAccount() = runBlocking {
        logInWithPastedToken("lesh")
        assertFalse("the only account", auth.logInAgainPage("id-lesh").signedOut)
        logIn("other")
        assertTrue(auth.logInAgainPage("id-lesh").signedOut)
        assertFalse(auth.logInAgainPage("id-other").signedOut)
        assertFalse("force_verify" in auth.logInAgainPage("id-other").url)

        val restarted = repository().also { it.restore() }
        assertFalse(restarted.logInAgainPage("id-other").signedOut)
        auth.remove("id-lesh")
        logInWithPastedToken("third")
        assertTrue("cleared with the account that went", auth.logInAgainPage("id-other").signedOut)
    }

    @Test
    fun theReminderIsAnsweredOncePerLogin() = runBlocking {
        logInWithPastedToken("lesh")
        auth.markEndingNotified("id-lesh")
        auth.markEndingSeen("id-lesh")
        val restarted = repository().also { it.restore() }
        assertTrue(restarted.account!!.let { it.endingNotified && it.endingSeen })

        accepted += "lesh-0-2"
        auth.addToken("lesh-0-2").getOrThrow()
        assertFalse(auth.account!!.let { it.endingNotified || it.endingSeen })
    }
}
