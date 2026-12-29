package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.TwitchLoginPage
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.testing.MainDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LoginViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    private val page = TwitchLoginPage("https://id.twitch.tv/oauth2/authorize?state=abc", verifier = "v")

    private fun viewModel(twitch: FakeTwitchLogin) = LoginViewModel(twitch.auth, { error("draws nothing") }, CoroutineScope(Job()))

    private suspend fun LoginViewModel.finished() = answer.first { it?.result != null }!!

    /** Turned meanwhile, the phone can have Twitch's page answer again. */
    @Test
    fun aPageLogsInOnceHoweverOftenItIsAnswered() = runTest {
        val twitch = FakeTwitchLogin(answer = { request ->
            if (request.url.encodedPath != "/oauth2/token") null
            else """{"access_token":"token-7","refresh_token":"r","expires_in":14400}"""
        })
        val vm = viewModel(twitch)
        repeat(2) { vm.handleRedirect("http://localhost?code=c0de&state=abc", page) }
        assertEquals("known at once, for the screen after the turn", page, vm.answer.value?.page)
        assertTrue(vm.finished().result!!.isSuccess)
        assertEquals("7", twitch.auth.account?.userId)
        assertEquals(1, twitch.requests.count { it.url.encodedPath == "/oauth2/token" })
    }

    @Test
    fun whatWentWrongWaitsForAScreenToSayIt() = runTest {
        val vm = viewModel(FakeTwitchLogin())
        vm.handleRedirect("http://localhost?error=access_denied&state=abc", page)
        val answer = vm.finished()
        assertTrue(answer.result!!.isFailure)
        vm.answerSeen(answer)
        assertEquals(null, vm.answer.value)
    }
}
