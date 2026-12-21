package me.lesh.chatter.ui.mod

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.chat.ChatterList
import me.lesh.chatter.testing.MainDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The list of a chat's chatters, as Twitch gives it, refuses it or takes its time. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChattersViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    private val asked = mutableListOf<CompletableDeferred<ChatterList?>>()
    private val some = ChatterList(listOf(ChatterList.Entry("viewer", "Viewer")), total = 1)

    private fun page(allowed: Boolean = true) = ChattersViewModel("forsen", MutableStateFlow(emptyMap()), { allowed }) {
        CompletableDeferred<ChatterList?>().also { asked += it }.await()
    }

    @Test
    fun loadsWhenThePageOpens() = runTest {
        val page = page()
        assertEquals(LoadedChatters(loading = true), page.chatters.value)
        runCurrent()

        asked.single().complete(some)
        runCurrent()
        assertEquals(LoadedChatters(some), page.chatters.value)
    }

    @Test
    fun aFailedLoadKeepsTheListBefore() = runTest {
        val page = page()
        runCurrent()
        asked.single().complete(some)
        runCurrent()

        page.refresh()
        assertEquals(LoadedChatters(some, loading = true), page.chatters.value)
        runCurrent()
        asked.last().complete(null)
        runCurrent()
        assertEquals(LoadedChatters(some, failed = true), page.chatters.value)
    }

    @Test
    fun asksOnceWhileALoadRuns() = runTest {
        val page = page()
        page.refresh()
        runCurrent()
        assertEquals(1, asked.size)
    }

    @Test
    fun anOlderLoginIsNotAskedFor() = runTest {
        val page = page(allowed = false)
        page.refresh()
        runCurrent()
        assertEquals(0, asked.size)
        assertEquals(LoadedChatters(), page.chatters.value)
    }

    @Test
    fun aNewLoginOverTheOpenPageCanLoad() = runTest {
        var allowed = false
        val page = ChattersViewModel("forsen", MutableStateFlow(emptyMap()), { allowed }) { some }
        runCurrent()

        allowed = true
        page.refresh()
        runCurrent()
        assertEquals(LoadedChatters(some), page.chatters.value)
    }
}
