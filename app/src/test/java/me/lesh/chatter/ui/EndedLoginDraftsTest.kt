package me.lesh.chatter.ui

import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.Refusal
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.testing.MemoryStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What was typed under an account whose login Twitch ended, e.g. after a password change. */
class EndedLoginDraftsTest {
    private val accepted = mutableSetOf<String>()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = request.header("Authorization").orEmpty().substringAfter(' ')
        val name = token.substringBefore('-')
        val (code, body) = when (request.url.encodedPath) {
            // https://dev.twitch.tv/docs/authentication/validate-tokens: 401 for a token that is no longer valid.
            "/oauth2/validate" -> if (token in accepted) {
                200 to """{"login":"$name","user_id":"id-$name","client_id":"${BuildConfig.TWITCH_CLIENT_ID}","scopes":[],"expires_in":0}"""
            } else {
                401 to """{"status":401,"message":"invalid access token"}"""
            }
            "/oauth2/token" -> 400 to """{"status":400,"message":"Invalid refresh token"}"""
            else -> 200 to """{"data":[]}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private val auth = AuthRepository(
        MemoryStore(),
        http,
        encrypt = { it },
        decrypt = { Decrypted.Plain(it) },
        clearWebSession = {},
    ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }

    private val scope = TestScope()
    private val sendIds = mutableListOf<String>()

    private fun composer() = Composer(
        scope,
        object : Outbox {
            override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult {
                sendIds += sendId
                return SendResult.Ok
            }
            override fun slowSeconds(channel: String) = 0
            override suspend fun report(result: SendResult) = Unit
        },
    )

    private var composer = composer()

    private suspend fun logIn(token: String, returning: String? = null) {
        accepted += token
        assertTrue(auth.addToken(token, returning = returning).isSuccess)
        followAccounts()
    }

    private suspend fun endLogin(token: String) {
        accepted -= token
        assertFalse(auth.refresh())
        followAccounts()
    }

    /** The same call as in MainViewModel, which cannot be built on the JVM; keep the two in step. */
    private fun followAccounts() = composer.useAccount(auth.account?.userId, auth.knownUserIds.value.toSet())

    private suspend fun writeAs(vararg accounts: String) {
        auth.restore()
        accounts.forEach { logIn("$it-1") }
        composer.show("forsen", listOf("forsen"))
        composer.input = TextFieldValue("a long thought")
    }

    @Test
    fun aDraftIsBackAfterLoggingInAgain() = runBlocking {
        writeAs("lesh")
        endLogin("lesh-1")
        assertEquals("", composer.input.text)

        logIn("lesh-2")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun aDraftIsBackWhenAnotherAccountTookOverMeanwhile() = runBlocking {
        writeAs("leshbot", "lesh")
        endLogin("lesh-1")
        assertEquals("id-leshbot", auth.account?.userId)
        assertEquals("", composer.input.text)

        logIn("lesh-2", returning = "id-lesh")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun aGuestDoesNotSeeTheDraft() = runBlocking {
        writeAs("lesh")
        endLogin("lesh-1")
        auth.continueAsGuest()
        followAccounts()
        assertEquals("", composer.input.text)
        assertEquals(emptySet<String>(), composer.draftPages)

        logIn("lesh-2")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun aDraftIsBackWhenTheProcessEndedBeforeLoggingInAgain() = runBlocking {
        writeAs("lesh")
        endLogin("lesh-1")
        val saved = composer.save()!!

        composer = composer().apply { restore(saved) }
        followAccounts()
        composer.show("forsen", listOf("forsen"))
        assertEquals("", composer.input.text)

        logIn("lesh-2")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun aRefusedMessageWaitsForTheEndedLogin() = runBlocking {
        writeAs("lesh")
        composer.send()
        scope.testScheduler.runCurrent()
        assertEquals("", composer.input.text)
        endLogin("lesh-1")
        composer.onRefused(Refusal("forsen", sendIds.single()))

        logIn("lesh-2")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun removingTheAccountDropsItsDraftAtOnce() = runBlocking {
        writeAs("lesh")
        endLogin("lesh-1")
        auth.remove("id-lesh")
        followAccounts()
        assertNull(composer.save())
        assertFalse(composer.hasUnsent)

        logIn("lesh-2")
        assertEquals("", composer.input.text)
    }

    @Test
    fun loggingOutDropsTheDraftAtOnce() = runBlocking {
        writeAs("leshbot", "lesh")
        auth.logout()
        followAccounts()
        assertNull(composer.save())

        logIn("lesh-2")
        assertEquals("", composer.input.text)
    }
}
