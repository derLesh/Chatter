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
class FollowedChannelOffersTest {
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
            return live.take(count).map { HelixStream(userId = "id-$it", userLogin = it, userName = it.uppercase(), gameName = "Chess") }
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

    private fun newOffers() = FollowedChannelOffers(auth, open, { follows }, { removed }, { now })

    private fun TestScope.show(followed: FollowedChannelOffers): Job = backgroundScope.launch { followed.keepOffering() }.also { runCurrent() }

    private fun TestScope.shown() = newOffers().also { show(it) }

    private fun FollowedChannelOffers.logins() = offers.value?.map { it.channel.login }

    @Test
    fun theThreeMostWatchedLiveChannelsAreEnough() = runTest {
        follows.live = listOf("a", "b", "c", "d")
        follows.recent = listOf("x")
        val followed = shown()
        assertEquals(listOf("a", "b", "c"), followed.logins())
        assertEquals(listOf("live 1", "users 3"), follows.asked)
        val first = followed.offers.value.orEmpty().first()
        assertEquals("Chess", first.category)
        assertEquals(true, first.channel.isLive)
        assertEquals("https://id-a", first.channel.thumbnailUrl)
    }

    @Test
    fun theOnesFollowedLastFillUpWhatIsNotLive() = runTest {
        follows.live = listOf("a")
        follows.recent = listOf("x", "a", "y", "z")
        val followed = shown()
        assertEquals(listOf("a", "x", "y"), followed.logins())
        assertEquals(listOf(true, false, false), followed.offers.value?.map { it.channel.isLive })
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
            val followed = newOffers()
            assertEquals(emptyList<String>(), followed.logins())
            show(followed)
            assertEquals(emptyList<String>(), followed.logins())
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
        val followed = newOffers()
        val onScreen = show(followed)
        assertEquals(emptyList<String>(), followed.logins())

        onScreen.cancel()
        follows.online = true
        show(followed)
        assertEquals(listOf("a", "b", "c"), followed.logins())
    }

    @Test
    fun aLaterRequestThatFailsKeepsWhatIsThere() = runTest {
        follows.live = listOf("a")
        follows.recentFails = true
        follows.picturesFail = true
        val followed = shown()
        assertEquals(listOf("a"), followed.logins())
        assertEquals("", followed.offers.value?.single()?.channel?.thumbnailUrl)
    }

    @Test
    fun aFailedLookIsRepeatedWhenTheOnlyLiveChannelWasJustRemoved() = runTest {
        removed = setOf("a")
        follows.live = listOf("a")
        follows.recent = listOf("x")
        follows.recentFails = true
        val followed = newOffers()
        show(followed).cancel()
        assertEquals(emptyList<String>(), followed.logins())

        follows.recentFails = false
        show(followed)
        assertEquals(listOf("x"), followed.logins())
    }

    @Test
    fun nothingIsAskedWhileChannelsAreOpenOrTheListIsNotRead() = runTest {
        open.value = null
        val followed = shown()
        assertEquals(emptyList<String>(), follows.asked)
        open.value = listOf("forsen")
        runCurrent()
        assertEquals(emptyList<String>(), follows.asked)
        assertNull(followed.offers.value)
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
        val followed = newOffers()
        show(followed).cancel()
        now += 4 * 60_000L
        show(followed).cancel()
        assertEquals(2, follows.asked.size)

        now += 2 * 60_000L
        follows.live = listOf("d", "e", "f")
        show(followed)
        assertEquals(listOf("d", "e", "f"), followed.logins())
    }

    @Test
    fun lookingElsewhereKeepsTheTicksUntilAChannelIsRemoved() = runTest {
        follows.live = listOf("a", "b", "c", "d")
        val followed = newOffers()
        show(followed).cancel()
        followed.toggle("b")
        show(followed).cancel()
        assertEquals(setOf("b"), followed.selectedLogins.value)

        // Added, and removed again soon after.
        removed = setOf("b")
        show(followed)
        assertEquals(listOf("a", "c", "d"), followed.logins())
        assertEquals(emptySet<String>(), followed.selectedLogins.value)
    }

    @Test
    fun aSwitchOfAccountEndsTheRunningLook() = runTest {
        follows.live = listOf("a", "b", "c")
        val answer = CompletableDeferred<Unit>()
        follows.beforeAnswer = { answer.await() }
        val followed = shown()
        auth.value = loggedIn("2")
        runCurrent()
        answer.complete(Unit)
        runCurrent()
        assertEquals(listOf("live 1", "live 2", "users 3"), follows.asked)
        assertEquals(listOf("a", "b", "c"), followed.logins())
    }

    @Test
    fun anotherAccountGetsItsOwnOffersAndNoTicks() = runTest {
        follows.live = listOf("a", "b", "c")
        val followed = shown()
        followed.toggle("a")
        auth.value = loggedIn("2")
        runCurrent()
        assertEquals(listOf("live 1", "users 3", "live 2", "users 3"), follows.asked)
        assertEquals(emptySet<String>(), followed.selectedLogins.value)
    }

    @Test
    fun tickedChannelsAreAddedInTheOrderShown() = runTest {
        follows.live = listOf("a", "b", "c")
        val followed = shown()
        listOf("c", "b", "a", "b").forEach(followed::toggle)
        assertEquals(listOf("a", "c"), followed.selectedChannels().map { it.login })
    }
}
