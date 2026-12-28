package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.auth.TwitchLoginPage
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginViewModelTest {
    private val page = TwitchLoginPage("https://id.twitch.tv/oauth2/authorize?state=abc", verifier = "v")

    private fun viewModel(twitch: FakeTwitchLogin) = LoginViewModel(twitch.auth, { error("draws nothing") }, CoroutineScope(Job()))

    /** Turning the phone cancels the coroutine of the page while the account's picture still loads. */
    @Test
    fun aLoginPageIsFinishedAlsoWhenThePhoneTurnsMeanwhile() = runBlocking {
        lateinit var login: Job
        val twitch = FakeTwitchLogin(answer = { request ->
            if (request.url.encodedPath == "/oauth2/token") {
                """{"access_token":"token-7","refresh_token":"r","expires_in":14400}"""
            } else {
                login.cancel()
                null
            }
        })
        val vm = viewModel(twitch)
        login = launch { vm.handleRedirect("http://localhost?code=c0de&state=abc", page) }
        login.join()
        assertTrue(login.isCancelled)
        assertEquals("7", twitch.auth.account?.userId)
        assertEquals(page, vm.finishedPage.value)
    }

    @Test
    fun aFailedLoginLeavesThePageOpen() = runBlocking {
        val vm = viewModel(FakeTwitchLogin())
        assertTrue(vm.handleRedirect("http://localhost?error=access_denied&state=abc", page)!!.isFailure)
        assertEquals(null, vm.finishedPage.value)
    }
}
