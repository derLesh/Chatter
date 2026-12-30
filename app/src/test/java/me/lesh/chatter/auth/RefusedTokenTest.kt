package me.lesh.chatter.auth

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.net.NotLoggedInException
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
import java.util.Collections

/** Requests Twitch refuses with a 401, and what becomes of them and of the login. */
class RefusedTokenTest {
    private val store = MemoryStore()

    /** The tokens Twitch takes. */
    private val valid: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** Every request, as its path and the token it came with. */
    private val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Null when the answer never comes. */
    private var checkAnswer: () -> Int? = { 200 }
    private var renewalAnswer = 200
    private var onRenewal: () -> Unit = {}
    private var nextRenewalAnswerIsLost = false

    /** Each works once. A second use also ends the token given out for the first. */
    private val usedRefreshTokens: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** What Helix answers instead of looking at the token. */
    private var helixAnswer: Pair<Int, String>? = null

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = request.header("Authorization").orEmpty().substringAfter(' ')
        val path = request.url.encodedPath
        requests += "$path $token".trim()
        val (code, body) = when (path) {
            "/oauth2/validate" -> when (val answer = checkAnswer() ?: throw IOException("timeout")) {
                200 if token in valid ->
                    200 to """{"login":"lesh","user_id":"1","scopes":[],"expires_in":$FOUR_HOURS_S}"""
                200 -> 401 to """{"status":401,"message":"invalid access token"}"""
                else -> answer to ""
            }
            "/oauth2/token" -> {
                val used = Buffer().also { request.body!!.writeTo(it) }.readUtf8().substringAfter("refresh_token=").substringBefore('&')
                onRenewal()
                val code = when {
                    renewalAnswer != 200 -> renewalAnswer
                    usedRefreshTokens.add(used) -> 200.also { valid += "$used-token" }
                    else -> 400.also { valid -= "$used-token" }
                }
                if (nextRenewalAnswerIsLost) {
                    nextRenewalAnswerIsLost = false
                    throw IOException("connection reset")
                }
                code to """{"access_token":"$used-token","refresh_token":"$used-next","expires_in":$FOUR_HOURS_S}"""
            }
            else -> helixAnswer ?: when {
                token !in valid -> INVALID_TOKEN
                path == WHISPERS -> 204 to ""
                else -> 200 to """{"data":[]}"""
            }
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    /** By default the stored end lies ahead although [token] is over, as after the phone's clock was set. */
    private fun stored(userId: String, token: String, refreshToken: String? = "refresh$userId", endsIn: Long = HOUR) = StoredAccount(
        "user$userId",
        userId,
        "enc:$token",
        refreshToken?.let { "enc:$it" },
        renewedAt = System.currentTimeMillis() + endsIn - 4 * HOUR,
        expiresAt = System.currentTimeMillis() + endsIn,
        scopes = emptyList(),
    )

    /** The first of [accounts] is the active one. What the start itself asks Twitch is left out of [requests]. */
    private suspend fun started(vararg accounts: StoredAccount): AuthRepository {
        store.edit { it[stringPreferencesKey("accounts")] = AccountStore.encode(accounts.toList()) }
        return started()
    }

    private suspend fun started(): AuthRepository {
        val auth = AuthRepository(
            store,
            http,
            encrypt = { "enc:$it" },
            decrypt = { Decrypted.Plain(it.removePrefix("enc:")) },
            clearWebSession = {},
        )
        // Without the profiles, whose requests would renew the login before the test does.
        auth.helix = HelixApi(http) { null }
        auth.restore()
        auth.helix = HelixApi(http, renew = auth::renewed) { auth.freshToken() }
        return auth
    }

    private fun count(path: String) = requests.count { it.substringBefore(' ') == path }

    private suspend fun failureOf(request: suspend () -> Unit): IOException? = try {
        request()
        null
    } catch (e: IOException) {
        e
    }

    private suspend fun whisperFailure(helix: HelixApi) = failureOf { helix.sendWhisper("1", "2", "hello") }

    /** What became of [REQUESTS_TOGETHER] requests made at the same time. */
    private suspend fun failuresTogether(helix: HelixApi): List<IOException?> = coroutineScope {
        List(REQUESTS_TOGETHER) { async(Dispatchers.IO) { failureOf { helix.channelInfo("$it") } } }.awaitAll()
    }

    @Test
    fun aWhisperGoesOutAlthoughTheStoredEndOfTheLoginIsWrong() = runBlocking {
        val auth = started(stored("1", "old"))

        assertEquals(null, whisperFailure(auth.helix))
        assertEquals(listOf("$WHISPERS old", "$VALIDATE old", TOKEN, "$WHISPERS refresh1-token"), requests)
        assertEquals("refresh1-token", auth.token)
    }

    /** The phone wakes up after a night, and the first request of all runs into a timeout. */
    @Test
    fun aWhisperGoesOutRightAfterTheLoginCouldNotBeChecked() = runBlocking {
        var checks = 0
        checkAnswer = { if (checks++ == 0) null else 200 }
        val auth = started(stored("1", "old", endsIn = -5 * HOUR))
        assertEquals("the start could not renew it", "old", auth.token)

        assertEquals(null, whisperFailure(auth.helix))
        assertEquals("refresh1-token", auth.token)
    }

    @Test
    fun requestsRefusedTogetherRenewTheLoginOnce() = runBlocking {
        val auth = started(stored("1", "old"))

        assertEquals(List(REQUESTS_TOGETHER) { null }, failuresTogether(auth.helix))
        assertEquals(1, count(VALIDATE))
        assertEquals(1, count(TOKEN))
    }

    /** As when the chat's login is refused, or the token is about to end, at the same moment. */
    @Test
    fun refusedRequestsAndARegularRenewalUseTheRefreshTokenOnce() = runBlocking {
        val auth = started(stored("1", "old"))
        val before = auth.account
        coroutineScope {
            val requests = async { failuresTogether(auth.helix) }
            val renewals = List(REQUESTS_TOGETHER) { async(Dispatchers.IO) { auth.refresh(before) } }
            assertEquals(List(REQUESTS_TOGETHER) { null }, requests.await())
            assertEquals(List(REQUESTS_TOGETHER) { true }, renewals.awaitAll())
        }
        assertEquals(1, count(TOKEN))
        assertTrue(auth.token in valid)
    }

    @Test
    fun theNextRefreshTokenIsThereAfterARestart() = runBlocking {
        whisperFailure(started(stored("1", "old")).helix)
        valid -= "refresh1-token"
        val restarted = started()

        assertEquals(null, whisperFailure(restarted.helix))
        assertEquals("refresh1-next-token", restarted.token)
    }

    /** The refresh token is used up then, and nobody has the new one. */
    @Test
    fun aLostAnswerToTheRenewalEndsTheLoginWithoutAskingOnAndOn() = runBlocking {
        nextRenewalAnswerIsLost = true
        val auth = started(stored("1", "old"))
        repeat(20) { assertEquals(401, (whisperFailure(auth.helix) as HttpException).code) }
        assertEquals("not used again by every request", 1, count(TOKEN))
        assertEquals("none is repeated", 20, count(WHISPERS))

        assertFalse(auth.refresh())
        assertEquals(listOf("1"), auth.ended.value.map { it.userId })
        repeat(20) { assertTrue(whisperFailure(auth.helix) is NotLoggedInException) }
        assertEquals(2, count(TOKEN))
        assertEquals(20, count(WHISPERS))
    }

    @Test
    fun aRefreshTokenThatIsUsedUpEndsOnlyItsOwnLogin() = runBlocking {
        valid += "other"
        usedRefreshTokens += "refresh1"
        val auth = started(stored("1", "old"), stored("2", "other"))
        val asFirst = auth.helix.onlyWhile { auth.account?.userId == "1" }

        assertTrue(whisperFailure(asFirst) != null)
        assertEquals(listOf("1"), auth.ended.value.map { it.userId })
        assertEquals("other", auth.token)
        assertEquals("$WHISPERS old", requests.single { it.startsWith(WHISPERS) })
        assertEquals(1, count(TOKEN))
    }

    @Test
    fun aRefreshTokenIsNotSentAgainByEachRefusedRequest() = runBlocking {
        renewalAnswer = 503
        val auth = started(stored("1", "old"))
        failuresTogether(auth.helix)

        assertEquals(1, count(TOKEN))
        assertEquals("old", auth.token)
    }

    @Test
    fun refusedRequestsDoNotEachWaitForACheckThatFails() = runBlocking {
        checkAnswer = { 503 }
        val auth = started(stored("1", "old"))
        failuresTogether(auth.helix)

        assertEquals(1, count(VALIDATE))
        assertEquals(0, count(TOKEN))
    }

    @Test
    fun aLoginTwitchAcceptsStaysWhenHelixRefusesIt() = runBlocking {
        valid += "old"
        helixAnswer = INVALID_TOKEN
        val auth = started(stored("1", "old"))
        repeat(20) { assertEquals(401, (whisperFailure(auth.helix) as HttpException).code) }

        assertEquals("none is repeated with the same token", 20, count(WHISPERS))
        assertEquals(1, count(VALIDATE))
        assertEquals(0, count(TOKEN))
        assertEquals("old", auth.token)
    }

    @Test
    fun aRequestIsRepeatedOnceWhenTheNewTokenIsRefusedToo() = runBlocking {
        helixAnswer = INVALID_TOKEN
        val auth = started(stored("1", "old"))
        repeat(20) { assertEquals(401, (whisperFailure(auth.helix) as HttpException).code) }

        assertEquals(21, count(WHISPERS))
        assertEquals(1, count(TOKEN))
        assertEquals("refresh1-token", auth.token)
    }

    @Test
    fun noOtherAnswerRepeatsAWhisperOrTouchesTheLogin() = runBlocking {
        val auth = started(stored("1", "old"))
        listOf(
            401 to """{"status":401,"message":"The user in the from_user_id query parameter must have a verified phone number."}""",
            401 to """{"status":401,"message":"Missing scope: user:manage:whispers"}""",
            403 to """{"status":403,"message":"The recipient's settings prevent this sender from whispering them."}""",
            429 to "",
            503 to "",
        ).forEach { answer ->
            helixAnswer = answer
            requests.clear()
            assertEquals(answer.first, (whisperFailure(auth.helix) as HttpException).code)
            assertEquals(listOf("$WHISPERS old"), requests)
        }
    }

    /** The user switches while the login of the first account is being renewed. */
    @Test
    fun aRefusedRequestIsNotRepeatedAsTheNextAccount() = runBlocking {
        valid += "other"
        val auth = started(stored("1", "old"), stored("2", "other"))
        onRenewal = { runBlocking { auth.switchTo("2") } }
        val asFirst = auth.helix.onlyWhile { auth.account?.userId == "1" }

        assertTrue(whisperFailure(asFirst) is NotLoggedInException)
        assertEquals("2", auth.account?.userId)
        assertEquals("$WHISPERS old", requests.single { it.startsWith(WHISPERS) })
    }

    @Test
    fun aRequestOfNoCertainAccountIsNotRepeatedAsTheNextOneEither() = runBlocking {
        valid += "other"
        val auth = started(stored("1", "old"), stored("2", "other"))
        onRenewal = { runBlocking { auth.switchTo("2") } }

        assertEquals(401, (whisperFailure(auth.helix) as HttpException).code)
        assertEquals("$WHISPERS old", requests.single { it.startsWith(WHISPERS) })
    }

    @Test
    fun aLoginThatCannotBeRenewedIsLeftAlone() = runBlocking {
        val auth = started(stored("1", "old", refreshToken = null))

        assertEquals(401, (whisperFailure(auth.helix) as HttpException).code)
        assertEquals(listOf("$WHISPERS old"), requests)
        assertEquals("old", auth.token)
    }

    private companion object {
        const val HOUR = 60 * 60_000L
        const val REQUESTS_TOGETHER = 40
        const val FOUR_HOURS_S = 4 * 60 * 60
        const val VALIDATE = "/oauth2/validate"
        const val TOKEN = "/oauth2/token"
        const val WHISPERS = "/helix/whispers"
        val INVALID_TOKEN = 401 to """{"error":"Unauthorized","status":401,"message":"Invalid OAuth token"}"""
    }
}
