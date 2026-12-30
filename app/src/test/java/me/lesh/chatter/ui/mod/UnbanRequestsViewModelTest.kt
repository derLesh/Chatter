package me.lesh.chatter.ui.mod

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.chat.UnbanRequest
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.ui.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Answering unban requests, also when the user leaves the page before Twitch took the answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class UnbanRequestsViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    private val request = UnbanRequest("r1", userId = "7", login = "viewer", name = "Viewer", text = "sorry", askedAt = 0)
    private var loads = 0
    private var loaded = true
    private val twitch = CompletableDeferred<Boolean>()
    private val answered = mutableListOf<String>()

    private fun TestScope.page(allowed: Boolean = true) = UnbanRequestsViewModel(
        channel = "forsen",
        channelInfo = MutableStateFlow(emptyMap()),
        pending = MutableStateFlow(mapOf("forsen" to listOf(request))),
        loginAllows = { allowed },
        load = { loads++; loaded },
        resolve = { request, approve, answer -> twitch.await().also { answered += "${request.id} $approve $answer" } },
        lastingScope = backgroundScope,
    )

    @Test
    fun loadsOnceWhenThePageOpens() = runTest {
        page()
        runCurrent()
        assertEquals(1, loads)
    }

    @Test
    fun anOlderLoginLoadsNothing() = runTest {
        page(allowed = false)
        runCurrent()
        assertEquals(0, loads)
    }

    @Test
    fun saysWhenTheRequestsDidNotLoad() = runTest {
        loaded = false
        assertEquals(UiMessage(R.string.unban_requests_failed), page().messages.first())
    }

    @Test
    fun saysWhoCouldNotBeUnbanned() = runTest {
        val page = page()
        page.answer(request, approve = true, answer = null)
        twitch.complete(false)
        assertEquals(UiMessage(R.string.unban_requests_unban_failed, fill = "Viewer"), page.messages.first())
    }

    @Test
    fun saysWhenTwitchRefusedADenial() = runTest {
        val page = page()
        page.answer(request, approve = false, answer = null)
        twitch.complete(false)
        assertEquals(UiMessage(R.string.unban_requests_answer_failed), page.messages.first())
    }

    @Test
    fun anAnswerReachesTwitchAfterThePageClosed() = runTest {
        val screen = ViewModelStore()
        val page = page().also { screen.put("page", it) }
        page.answer(request, approve = false, answer = "no")
        runCurrent()
        screen.clear()

        twitch.complete(true)
        runCurrent()
        assertEquals(listOf("r1 false no"), answered)
    }
}
