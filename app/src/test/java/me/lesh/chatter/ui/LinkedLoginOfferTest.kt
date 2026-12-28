package me.lesh.chatter.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** A login from the website, asked about before it logs in, and the answers Twitch gives late. */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkedLoginOfferTest {
    private val owners = mutableMapOf<String, CompletableDeferred<Result<String>>>()
    private val loggedIn = mutableListOf<String>()
    private val revoked = mutableListOf<String>()
    private var logInResult = Result.success(Unit)

    private fun TestScope.offer() = LinkedLoginOffer(
        scope = backgroundScope,
        lastingScope = backgroundScope,
        ownerOf = { owners.getOrPut(it) { CompletableDeferred() }.await() },
        logIn = { loggedIn += it; logInResult },
        revoke = { revoked += it },
    )

    @Test
    fun asksOnceTwitchNamedTheLogin() = runTest {
        val offer = offer()
        offer.offer("a")
        runCurrent()
        assertEquals(LinkedLogin.Checking("a"), offer.state.value)

        owners.getValue("a").complete(Result.success("lesh"))
        runCurrent()
        assertEquals(LinkedLogin.Ready("a", "lesh"), offer.state.value)
    }

    @Test
    fun aNewerLinkDropsTheAnswerForTheOlderOne() = runTest {
        val offer = offer()
        offer.offer("a")
        runCurrent()
        offer.offer("b")
        runCurrent()

        owners.getValue("a").complete(Result.success("stranger"))
        runCurrent()
        assertEquals(LinkedLogin.Checking("b"), offer.state.value)
    }

    @Test
    fun aNoRevokesTheTokenAndDropsTheLateAnswer() = runTest {
        val offer = offer()
        offer.offer("a")
        runCurrent()
        offer.dismiss()
        runCurrent()
        assertEquals(listOf("a"), revoked)

        owners.getValue("a").complete(Result.success("lesh"))
        runCurrent()
        assertNull(offer.state.value)
    }

    @Test
    fun aYesLogsInAndClosesTheSheet() = runTest {
        val offer = offer()
        offer.offer("a")
        owners.getOrPut("a") { CompletableDeferred() }.complete(Result.success("lesh"))
        runCurrent()

        offer.accept(offer.state.value as LinkedLogin.Ready)
        assertEquals(LinkedLogin.Saving("a", "lesh"), offer.state.value)
        runCurrent()
        assertEquals(listOf("a"), loggedIn)
        assertNull(offer.state.value)
        assertEquals(emptyList<String>(), revoked)
    }

    @Test
    fun aFailedLoginComesBackWithItsReason() = runTest {
        val error = IOException("offline")
        logInResult = Result.failure(error)
        val offer = offer()
        offer.offer("a")
        owners.getOrPut("a") { CompletableDeferred() }.complete(Result.success("lesh"))
        runCurrent()

        offer.accept(offer.state.value as LinkedLogin.Ready)
        runCurrent()
        assertEquals(LinkedLogin.Failed("a", error), offer.state.value)
    }

    @Test
    fun aYesBeforeTwitchAnsweredDoesNothing() = runTest {
        val offer = offer()
        offer.offer("a")
        runCurrent()
        offer.accept(LinkedLogin.Ready("a", "lesh"))
        runCurrent()
        assertEquals(emptyList<String>(), loggedIn)
        assertEquals(LinkedLogin.Checking("a"), offer.state.value)
    }

    @Test
    fun aLinkOpenedWhileTheLastLoginIsSavedIsStillAskedAbout() = runTest {
        val offer = offer()
        offer.offer("a")
        owners.getOrPut("a") { CompletableDeferred() }.complete(Result.success("lesh"))
        runCurrent()
        offer.accept(offer.state.value as LinkedLogin.Ready)
        offer.offer("b")
        runCurrent()
        assertEquals(listOf("a"), loggedIn)
        assertEquals(LinkedLogin.Checking("b"), offer.state.value)
    }

    @Test
    fun aYesIsForTheLoginTheUserSaw() = runTest {
        val offer = offer()
        offer.offer("a")
        owners.getOrPut("a") { CompletableDeferred() }.complete(Result.success("lesh"))
        runCurrent()
        val shown = offer.state.value as LinkedLogin.Ready
        offer.offer("b")
        owners.getOrPut("b") { CompletableDeferred() }.complete(Result.success("stranger"))
        runCurrent()

        offer.accept(shown)
        runCurrent()
        assertEquals(emptyList<String>(), loggedIn)
        assertEquals(LinkedLogin.Ready("b", "stranger"), offer.state.value)
    }
}
