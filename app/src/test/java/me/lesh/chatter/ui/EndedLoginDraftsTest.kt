package me.lesh.chatter.ui

import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.Refusal
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** What was typed under an account whose login Twitch ended, e.g. after a password change. */
class EndedLoginDraftsTest {
    private val twitch = FakeTwitchLogin()
    private val auth = twitch.auth

    private val scope = TestScope()
    private val sendIds = mutableListOf<String>()

    private fun composer() = Composer(
        scope,
        object : QuietOutbox() {
            override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult {
                sendIds += sendId
                return SendResult.Ok
            }
        },
    )

    private var composer = composer()

    private suspend fun logIn(id: String, returning: String? = null) {
        twitch.ended -= id
        auth.addToken(twitch.token(id), returning = returning).getOrThrow()
        followAccounts()
    }

    private suspend fun endLogin(id: String) {
        twitch.ended += id
        assertFalse(auth.refresh())
        followAccounts()
    }

    /** The same call as in MainViewModel, which cannot be built on the JVM; keep the two in step. */
    private fun followAccounts() = composer.useAccount(auth.account?.userId, auth.knownUserIds.value.toSet())

    private suspend fun writeAs(vararg accounts: String) {
        auth.restore()
        accounts.forEach { logIn(it) }
        composer.show("forsen", listOf("forsen"))
        composer.input = TextFieldValue("a long thought")
    }

    @Test
    fun aDraftIsBackAfterLoggingInAgain() = runBlocking {
        writeAs("lesh")
        endLogin("lesh")
        assertEquals("", composer.input.text)

        logIn("lesh")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun aDraftIsBackWhenAnotherAccountTookOverMeanwhile() = runBlocking {
        writeAs("leshbot", "lesh")
        endLogin("lesh")
        assertEquals("leshbot", auth.account?.userId)
        assertEquals("", composer.input.text)

        logIn("lesh", returning = "lesh")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun aGuestDoesNotSeeTheDraft() = runBlocking {
        writeAs("lesh")
        endLogin("lesh")
        auth.continueAsGuest()
        followAccounts()
        assertEquals("", composer.input.text)
        assertEquals(emptySet<String>(), composer.draftPages)

        logIn("lesh")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun aDraftIsBackWhenTheProcessEndedBeforeLoggingInAgain() = runBlocking {
        writeAs("lesh")
        endLogin("lesh")
        val saved = composer.save()!!

        composer = composer().apply { restore(saved) }
        followAccounts()
        composer.show("forsen", listOf("forsen"))
        assertEquals("", composer.input.text)

        logIn("lesh")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun aRefusedMessageWaitsForTheEndedLogin() = runBlocking {
        writeAs("lesh")
        composer.send()
        scope.testScheduler.runCurrent()
        assertEquals("", composer.input.text)
        endLogin("lesh")
        composer.onRefused(Refusal("forsen", sendIds.single()))

        logIn("lesh")
        assertEquals("a long thought", composer.input.text)
    }

    @Test
    fun removingTheAccountDropsItsDraftAtOnce() = runBlocking {
        writeAs("lesh")
        endLogin("lesh")
        auth.remove("lesh")
        followAccounts()
        assertNull(composer.save())
        assertFalse(composer.hasUnsent)

        logIn("lesh")
        assertEquals("", composer.input.text)
    }

    @Test
    fun loggingOutDropsTheDraftAtOnce() = runBlocking {
        writeAs("leshbot", "lesh")
        auth.logout()
        followAccounts()
        assertNull(composer.save())

        logIn("lesh")
        assertEquals("", composer.input.text)
    }
}
