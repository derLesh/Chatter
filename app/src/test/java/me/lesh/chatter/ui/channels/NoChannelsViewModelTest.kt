package me.lesh.chatter.ui.channels

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.net.FollowsApi
import me.lesh.chatter.net.HelixFollowedChannel
import me.lesh.chatter.net.HelixStream
import me.lesh.chatter.net.HelixUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** Which followed channels the empty chat window offers, and when it asks Twitch for them. */
@OptIn(ExperimentalCoroutinesApi::class)
class NoChannelsViewModelTest {
    private class FakeFollows : FollowsApi {
        var live = emptyList<String>()
        var recent = emptyList<String>()
        var online = true
        var recentFails = false
        var picturesFail = false
        val asked = mutableListOf<String>()
        var beforeAnswer: suspend () -> Unit = {}

        private suspend fun answer(request: String, fails: Boolean = false) {
            asked += request
            beforeAnswer()
            if (fails || !online) throw IOException("offline")
        }

        override suspend fun mostWatchedFollowed(userId: String, count: Int): List<HelixStream> {
            answer("live $userId")
            return live.take(count).map { HelixStream("id-$it", it, it.uppercase(), gameName = "Chess") }
        }

        override suspend fun lastFollowed(userId: String, count: Int): List<HelixFollowedChannel> {
            answer("recent $userId", recentFails)
            return recent.take(count).map { HelixFollowedChannel(it, it.uppercase(), "id-$it") }
        }

        override suspend fun usersById(ids: List<String>): List<HelixUser> {
            answer("users ${ids.size}", picturesFail)
            return ids.map { HelixUser(it, it.removePrefix("id-"), "", profileImageUrl = "https://$it") }
        }
    }

    private val follows = FakeFollows()
    private val auth = MutableStateFlow<AuthState>(loggedIn("1"))
    private val open = MutableStateFlow<List<String>?>(emptyList())
    private var removed = emptySet<String>()
    private var now = 0L

    private fun loggedIn(userId: String, scopes: Set<String> = setOf("user:read:follows")) =
        AuthState.LoggedIn(Account("me", userId, "token", refreshToken = null, expiresAt = Long.MAX_VALUE, scopes = scopes))

    private fun viewModel() = NoChannelsViewModel(auth, open, follows, { removed }, { now })

    private fun TestScope.show(vm: NoChannelsViewModel): Job = backgroundScope.launch { vm.keepOffering() }.also { runCurrent() }

    private fun TestScope.shown() = viewModel().also { show(it) }

    private fun NoChannelsViewModel.logins() = offers.value?.map { it.channel.login }

    @Test
    fun theThreeMostWatchedLiveChannelsAreEnough() = runTest {
        follows.live = listOf("a", "b", "c", "d")
        follows.recent = listOf("x")
        val vm = shown()
        assertEquals(listOf("a", "b", "c"), vm.logins())
        assertEquals(listOf("live 1", "users 3"), follows.asked)
        val first = vm.offers.value.orEmpty().first()
        assertEquals("Chess", first.category)
        assertEquals(true, first.channel.isLive)
        assertEquals("https://id-a", first.channel.thumbnailUrl)
    }

    @Test
    fun theOnesFollowedLastFillUpWhatIsNotLive() = runTest {
        follows.live = listOf("a")
        follows.recent = listOf("x", "a", "y", "z")
        val vm = shown()
        assertEquals(listOf("a", "x", "y"), vm.logins())
        assertEquals(listOf(true, false, false), vm.offers.value?.map { it.channel.isLive })
    }

    @Test
    fun aJustRemovedChannelIsLeftOutAndAnotherTakesItsPlace() = runTest {
        removed = setOf("a", "x")
        follows.live = listOf("a", "b")
        follows.recent = listOf("x", "b", "y", "z", "w")
        assertEquals(listOf("b", "y", "z"), shown().logins())
    }

    @Test
    fun guestsAndLoginsWithoutThePermissionAreOfferedNothingFromTheStart() = runTest {
        for (state in listOf(AuthState.Guest, loggedIn("1", scopes = setOf("chat:read")))) {
            auth.value = state
            val vm = viewModel()
            assertEquals(emptyList<String>(), vm.logins())
            show(vm)
            assertEquals(emptyList<String>(), vm.logins())
        }
        assertEquals(emptyList<String>(), follows.asked)
    }

    @Test
    fun nobodyFollowedMeansNothingToOffer() = runTest {
        assertEquals(emptyList<String>(), shown().logins())
        assertEquals(listOf("live 1", "recent 1"), follows.asked)
    }

    @Test
    fun withoutNetworkNothingIsOfferedUntilTheWindowIsBackOnScreen() = runTest {
        follows.live = listOf("a", "b", "c")
        follows.online = false
        val vm = viewModel()
        val onScreen = show(vm)
        assertEquals(emptyList<String>(), vm.logins())

        onScreen.cancel()
        follows.online = true
        show(vm)
        assertEquals(listOf("a", "b", "c"), vm.logins())
    }

    @Test
    fun aLaterRequestThatFailsKeepsWhatIsThere() = runTest {
        follows.live = listOf("a")
        follows.recentFails = true
        follows.picturesFail = true
        val vm = shown()
        assertEquals(listOf("a"), vm.logins())
        assertEquals("", vm.offers.value?.single()?.channel?.thumbnailUrl)
    }

    @Test
    fun nothingIsAskedWhileChannelsAreOpenOrTheListIsNotRead() = runTest {
        open.value = null
        val vm = shown()
        assertEquals(emptyList<String>(), follows.asked)
        open.value = listOf("forsen")
        runCurrent()
        assertEquals(emptyList<String>(), follows.asked)
        assertNull(vm.offers.value)
    }

    @Test
    fun addingAChannelEndsARunningLook() = runTest {
        follows.live = listOf("a")
        val answer = CompletableDeferred<Unit>()
        follows.beforeAnswer = { answer.await() }
        shown()
        open.value = listOf("forsen")
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertEquals(listOf("live 1"), follows.asked)
    }

    @Test
    fun comingBackAsksAgainOnlyOnceTheAnswerIsOld() = runTest {
        follows.live = listOf("a", "b", "c")
        val vm = viewModel()
        show(vm).cancel()
        now += 4 * 60_000L
        show(vm).cancel()
        assertEquals(2, follows.asked.size)

        now += 2 * 60_000L
        follows.live = listOf("d", "e", "f")
        show(vm)
        assertEquals(listOf("d", "e", "f"), vm.logins())
    }

    @Test
    fun anotherAccountGetsItsOwnOffersAndNoTicks() = runTest {
        follows.live = listOf("a", "b", "c")
        val vm = shown()
        vm.toggle("a")
        auth.value = loggedIn("2")
        runCurrent()
        assertEquals(listOf("live 1", "users 3", "live 2", "users 3"), follows.asked)
        assertEquals(emptySet<String>(), vm.selectedLogins.value)
    }

    @Test
    fun tickedChannelsAreAddedInTheOrderShown() = runTest {
        follows.live = listOf("a", "b", "c")
        val vm = shown()
        listOf("c", "b", "a", "b").forEach(vm::toggle)
        assertEquals(listOf("a", "c"), vm.selectedChannels().map { it.login })
    }
}
