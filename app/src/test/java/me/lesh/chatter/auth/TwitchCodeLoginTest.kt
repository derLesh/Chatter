package me.lesh.chatter.auth

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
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
@OptIn(ExperimentalCoroutinesApi::class)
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
    private var scopes = "\"chat:read\""
    private var validateErrors = 0
    private var validateError = 503 to ""

    /** What Twitch says is left on a token it accepts: little enough that Chatter renews when asked to. */
    private var secondsLeft = 20 * 60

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
        if (validateErrors > 0) return validateError.also { validateErrors-- }
        return if (token in accepted) 200 to """{"login":"$name","user_id":"id-$name","scopes":[$scopes],"expires_in":$secondsLeft}"""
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
        encrypt = { if (keystoreErrors-- > 0) error("keystore") else "enc:$it" },
        decrypt = { text -> if (unreadable?.let { it in text } == true) Decrypted.Unavailable else Decrypted.Plain(text.removePrefix("enc:")) },
        clearWebSession = { sessionsCleared++ },
    ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }

    private var sessionsCleared = 0
    private var keystoreErrors = 0

    /** The account whose tokens the keystore does not decrypt. */
    private var unreadable: String? = null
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
        assertTrue(auth.handleRedirect("http://localhost/?code=&state=$state", page)!!.isFailure)
        assertEquals(
            "not the text of whoever forged it",
            "State mismatch",
            auth.handleRedirect("http://localhost/?error=e&error_description=Go+to+evil.example", page)!!.exceptionOrNull()!!.message,
        )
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

    private suspend fun endLogin(name: String) {
        accepted.removeAll { it.startsWith("$name-") }
        usedRefreshTokens += account(name).token
        assertFalse(auth.refresh(account(name)))
    }

    @Test
    fun anEndedAccountLoggedInAgainLeavesTheOneInUseActive() = runBlocking {
        logIn("lesh")
        logIn("other")
        endLogin("lesh")
        logIn("lesh")
        assertEquals("other", auth.account?.login)
        assertEquals(listOf("other", "lesh"), auth.accounts.value.map { it.login })
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)

        endLogin("lesh")
        logInWithPastedToken("lesh")
        assertEquals("by token too", "other", auth.account?.login)
        assertEquals("other", repository().also { it.restore() }.account?.login)
    }

    /** What the sheet's "Log in again" does right after the login in use ended. */
    @Test
    fun theAccountInUseIsInUseAgainAfterItsLoginEnded() = runBlocking {
        listOf("third", "other", "lesh").forEach { logIn(it) }
        endLogin("lesh")
        // The one that took over ends too, before the user was told.
        endLogin("third")
        assertEquals("other", auth.account?.login)
        val restarted = repository().also { it.restore() }
        assertEquals(listOf("lesh" to true, "third" to false), restarted.ended.value.map { it.login to it.wasActive })

        user = "third"
        answer(auth.addAccountPage(returning = "id-lesh")).getOrThrow()
        assertEquals("not the one that returns", "other", auth.account?.login)
        user = "lesh"
        answer(auth.addAccountPage(returning = "id-lesh")).getOrThrow()
        assertEquals("lesh", auth.account?.login)
    }

    @Test
    fun theUserIsToldWhoIsStillInUse() = runBlocking {
        val told = mutableListOf<String>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { auth.loggedInBeside.collect { told += it.login } }
        logIn("lesh")
        logIn("other")
        endLogin("lesh")
        yield()
        assertEquals("both took over", emptyList<String>(), told)
        logIn("lesh")
        yield()
        assertEquals(listOf("other"), told)
        listening.cancel()
    }

    @Test
    fun aNewAccountIsSwitchedToAlsoWhileAnotherOnesLoginHasEnded() = runBlocking {
        logIn("lesh")
        logIn("other")
        assertEquals("other", auth.account?.login)
        endLogin("lesh")
        logIn("third")
        assertEquals("third", auth.account?.login)
        assertEquals("still offered", listOf("lesh"), auth.ended.value.map { it.login })
        logInWithPastedToken("fourth")
        assertEquals("fourth", auth.account?.login)
        logIn("other")
        assertEquals("already here and logged in", "other", auth.account?.login)
    }

    @Test
    fun anEndedAccountIsActiveAgainWhenNobodyElseIs() = runBlocking {
        logIn("lesh")
        logIn("other")
        endLogin("other")
        endLogin("lesh")
        assertEquals(AuthState.LoggedOut, auth.state.value)
        logIn("lesh")
        assertEquals("lesh", auth.account?.login)

        endLogin("lesh")
        auth.continueAsGuest()
        logIn("other")
        assertEquals("other", auth.account?.login)
    }

    /** Twitch may have ended the login in use as well, without Chatter knowing yet. */
    @Test
    fun theAccountLoggedInAgainTakesOverOnceTheOneInUseTurnsOutToHaveEnded() = runBlocking {
        logIn("lesh")
        logIn("other")
        endLogin("lesh")
        logIn("lesh")
        endLogin("other")
        assertEquals("lesh", auth.account?.login)
        assertEquals("a sheet says so", listOf("other" to false), auth.ended.value.map { it.login to it.seen })
    }

    /** From the website or pasted, such a token only lasts some weeks. */
    @Test
    fun aTokenThatEndsDoesNotReplaceALoginThatRenewsItself() = runBlocking {
        logIn("lesh")
        logIn("other")
        logInWithPastedToken("lesh")
        assertTrue(account("lesh").renewsItself)
        assertEquals("the one asked for is used", "lesh", auth.account?.login)
        assertEquals("may log in another phone", emptyList<String>(), revoked)
    }

    @Test
    fun aTokenReplacesALoginThatIsOverOrMayDoLess() = runBlocking {
        logIn("lesh")
        accepted.clear()
        usedRefreshTokens += "lesh-1-1"
        logInWithPastedToken("lesh")
        assertEquals("lesh-0-1", auth.token)
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)

        logIn("other")
        scopes = """"chat:read","chat:edit""""
        logInWithPastedToken("other")
        assertEquals("other-0-1", auth.token)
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
        assertFalse(auth.logInAgainPage("id-other").signedOut)
        assertFalse("force_verify" in auth.logInAgainPage("id-other").url)

        val restarted = repository().also { it.restore() }
        assertFalse(restarted.logInAgainPage("id-other").signedOut)
        assertTrue(restarted.logInAgainPage("id-lesh").signedOut)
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

    /** The chat can refuse a login that works, and each renewal could cost it. */
    @Test
    fun aLoginTwitchAcceptsForLongerIsNotRenewed() = runBlocking {
        logIn("lesh")
        secondsLeft = 3 * 60 * 60
        repeat(5) { assertTrue(auth.refresh()) }
        assertEquals(0, renewals())
        assertEquals("lesh-1-1", auth.token)

        accepted -= "lesh-1-1"
        assertTrue(auth.refresh())
        assertEquals("refused by Twitch too", "lesh-1-2", auth.token)
    }

    @Test
    fun aRenewalWaitsWhileTwitchIsInTrouble() = runBlocking {
        logIn("lesh")
        validateErrors = 1
        assertTrue(auth.refresh())
        assertEquals(0, renewals())
        assertTrue(auth.refresh())
        assertEquals("lesh-1-2", auth.token)
    }

    @Test
    fun waitingRequestsDoNotRepeatAFailedRenewal() = runBlocking {
        storeLogin(expiresAt = System.currentTimeMillis() - 1_000)
        serverError = true
        auth.restore()
        val after = renewals()
        List(20) { async(Dispatchers.Default) { auth.freshToken() } }.forEach { assertEquals("lesh-1-1", it.await()) }
        assertEquals("once at the start", 1, after)
        assertEquals(after, renewals())

        serverError = false
        assertTrue("asked for in so many words", auth.refresh())
        assertEquals("lesh-1-2", auth.token)
    }

    @Test
    fun aRenewedLoginIsStoredThoughTheKeystoreFailsOnce() = runBlocking {
        logIn("lesh")
        beforeAnswer = { keystoreErrors = 1 }
        assertTrue(auth.refresh())
        assertEquals("lesh-1-2", auth.token)
        assertEquals("rlesh-1-2", repository().also { it.restore() }.account?.refreshToken)
    }

    @Test
    fun aRenewedLoginIsUsedThoughItCannotBeStored() = runBlocking {
        logIn("lesh")
        beforeAnswer = { keystoreErrors = Int.MAX_VALUE }
        assertTrue(auth.refresh())
        assertEquals("lesh-1-2", auth.token)
    }

    @Test
    fun nothingIsRenewedWhileTheKeystoreCouldNotStoreIt() = runBlocking {
        logIn("lesh")
        keystoreErrors = Int.MAX_VALUE
        assertTrue(auth.refresh())
        assertEquals(0, renewals())
    }

    /** Renewed while the clock was a day ahead, which has been set right since. */
    @Test
    fun aClockSetBackDoesNotKeepADeadToken() = runBlocking {
        val tomorrow = System.currentTimeMillis() + 24 * 60 * 60_000L
        storeLogin(expiresAt = tomorrow, renewedAt = tomorrow)
        auth.restore()
        assertEquals("lesh-1-2", auth.token)
        assertTrue(auth.account!!.renewedAt <= System.currentTimeMillis())
    }

    @Test
    fun aNewLoginSurvivesAFailedCheckAndIsGivenBackOtherwise() = runBlocking {
        validateErrors = 1
        logIn("lesh")
        assertEquals("lesh-1-1", auth.token)

        user = "other"
        validateErrors = 3
        assertTrue(answer(auth.addAccountPage()).isFailure)
        auth.revokePending()
        assertEquals(listOf("other-2-1", "rother-2-1"), revoked)
        assertEquals("lesh", auth.account?.login)
    }

    /** Twitch's page may know another account by now, and the active one should get the permissions. */
    @Test
    fun askingForMorePermissionsIsForTheActiveAccountOnly() = runBlocking {
        logIn("lesh")
        logIn("other")
        auth.switchTo("id-lesh")
        val page = auth.reauthorizePage()
        assertTrue(page.signedOut)
        assertTrue("force_verify=true" in page.url)
        assertTrue(answer(page).exceptionOrNull() is WrongAccountException)
        assertEquals("lesh", auth.account?.login)
    }

    /** Somebody may have logged in on the page before the user turned back. */
    @Test
    fun anAbandonedPageForAnotherAccountLeavesTheSessionUnknown() = runBlocking {
        logIn("lesh")
        assertFalse(auth.logInAgainPage("id-lesh").signedOut)
        auth.addAccountPage()
        assertTrue(auth.logInAgainPage("id-lesh").signedOut)
    }

    @Test
    fun anAbandonedPageForOneAccountIsNotTheOthersSession() = runBlocking {
        logIn("lesh")
        logIn("other")
        assertTrue(auth.logInAgainPage("id-lesh").signedOut)
        assertTrue("lesh may have logged in there", auth.logInAgainPage("id-other").signedOut)
        auth.saveWebSessionOwner()
        assertTrue(repository().also { it.restore() }.logInAgainPage("id-other").signedOut)
    }

    /** Rounded down, that is 0 seconds left, like a token that never ends. */
    @Test
    fun aLoginInItsLastSecondIsRenewed() = runBlocking {
        logIn("lesh")
        secondsLeft = 0
        assertTrue(auth.refresh())
        assertEquals("lesh-1-2", auth.token)
        assertTrue(auth.account!!.expiresAt < Long.MAX_VALUE)

        val end = System.currentTimeMillis() + 1_000
        storeLogin(expiresAt = end, refreshToken = null)
        accepted += "lesh-1-1"
        val old = repository().also { it.restore() }
        assertTrue(old.refresh())
        assertEquals("does not count as endless", end, old.account?.expiresAt)
    }

    /** From Twitch or a proxy in between: it says nothing about the refresh token. */
    @Test
    fun aFailedCheckNeverEndsTheLogin() = runBlocking {
        logIn("lesh")
        accepted -= "lesh-1-1"
        for (error in listOf(400 to "", 403 to "", 429 to "", 200 to "<html>Log in to the Wi-Fi</html>")) {
            validateError = error
            validateErrors = 1
            assertTrue("$error", auth.refresh())
            assertEquals("$error", 0, renewals())
        }
        assertTrue(auth.refresh())
        assertEquals("lesh-1-2", auth.token)
    }

    @Test
    fun aNewLoginCheckedBehindAWifiLoginPageIsGivenBack() = runBlocking {
        validateError = 200 to "<html>Log in to the Wi-Fi</html>"
        validateErrors = 1
        assertTrue(answer(auth.loginPage()).isFailure)
        auth.revokePending()
        assertEquals(listOf("lesh-1-1", "rlesh-1-1"), revoked)
    }

    @Test
    fun whatTheKeystoreRefusedIsStoredOnceItAnswers() = runTest {
        logIn("lesh")
        beforeAnswer = { keystoreErrors = Int.MAX_VALUE }
        assertTrue(auth.refresh())
        assertEquals("the used one", "rlesh-1-1", storedRefreshToken())

        backgroundScope.launch { auth.saveUnsaved() }
        keystoreErrors = 0
        repeat(200) {
            advanceTimeBy(100)
            if (storedRefreshToken() == "rlesh-1-2") return@runTest
            withContext(Dispatchers.IO) { delay(5) }
        }
        assertEquals("rlesh-1-2", storedRefreshToken())
    }

    private suspend fun storedRefreshToken() =
        AccountStore.decode(store.data.first()[stringPreferencesKey("accounts")]).single().refreshToken?.removePrefix("enc:")

    /** Only a new token needs it, so an account can go, end or be answered for without. */
    @Test
    fun changesWithoutANewTokenNeedNoKeystore() = runBlocking {
        logIn("lesh")
        logInWithPastedToken("other")
        logIn("third")
        keystoreErrors = Int.MAX_VALUE
        auth.markEndingSeen("id-third")
        accepted -= "other-0-1"
        assertFalse(auth.refresh(account("other")))
        auth.switchTo("id-lesh")
        auth.remove("id-third")
        assertEquals("lesh", auth.account?.login)

        val restarted = repository().also { it.restore() }
        assertEquals(listOf("lesh"), restarted.accounts.value.map { it.login })
        assertEquals(listOf("other"), restarted.ended.value.map { it.login })
        assertTrue("third-2-1" in revoked)
    }

    /** Its access token ran out hours ago, as nothing used it. */
    @Test
    fun aRequestGetsAWorkingTokenOfTheAccountThatTakesOver() = runBlocking {
        val now = System.currentTimeMillis()
        store.edit {
            it[stringPreferencesKey("accounts")] = AccountStore.encode(
                listOf("lesh", "other").map { name ->
                    StoredAccount(name, "id-$name", "enc:$name-1-1", "enc:r$name-1-1", expiresAt = now - 1_000, renewedAt = now - 5 * 60 * 60_000L)
                },
            )
        }
        usedRefreshTokens += "lesh-1-1"
        auth.restore()
        assertEquals(listOf("lesh"), auth.ended.value.map { it.login })
        assertEquals("other-1-2", auth.token)
    }

    @Test
    fun loggingInOneAccountLeavesTheOtherEndedOnesToBeTold() = runBlocking {
        logIn("lesh")
        logIn("other")
        logIn("third")
        for (name in listOf("lesh", "other")) {
            accepted -= account(name).token
            usedRefreshTokens += account(name).token
            auth.refresh(account(name))
        }
        logIn("lesh")
        assertEquals(listOf("other" to false), auth.ended.value.map { it.login to it.seen })
    }

    /** The keystore can stay silent right after the phone started. */
    @Test
    fun theActiveAccountIsActiveAgainOnceItCanBeRead() = runBlocking {
        logIn("other")
        logIn("lesh")
        unreadable = "lesh"
        val halfRead = repository().also { it.restore() }
        assertEquals("other", halfRead.account?.login)
        halfRead.markEndingSeen("id-other")
        unreadable = null
        assertEquals("lesh", repository().also { it.restore() }.account?.login)
    }

    @Test
    fun theOneAccountOfTheFirstVersionsKeepsItsEnd() = runBlocking {
        val end = System.currentTimeMillis() + 20 * 24 * 60 * 60_000L
        accepted += "lesh-0-1"
        store.edit {
            it[stringPreferencesKey("token")] = "enc:lesh-0-1"
            it[stringPreferencesKey("login")] = "lesh"
            it[stringPreferencesKey("user_id")] = "id-lesh"
            it[longPreferencesKey("expires_at")] = end
        }
        auth.restore()
        assertEquals(end, auth.account?.expiresAt)
        assertEquals(0L, auth.account?.renewedAt)
    }

    private fun renewals() = tokenRequests.count { it["grant_type"] == "refresh_token" }

    private suspend fun storeLogin(expiresAt: Long, renewedAt: Long = expiresAt - 4 * 60 * 60_000L, refreshToken: String? = "enc:rlesh-1-1") {
        store.edit {
            it[stringPreferencesKey("accounts")] = AccountStore.encode(
                listOf(StoredAccount("lesh", "id-lesh", "enc:lesh-1-1", refreshToken, expiresAt = expiresAt, renewedAt = renewedAt)),
            )
        }
    }
}
