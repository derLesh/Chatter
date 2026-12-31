package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.HelixClip
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** A clip's link is there before Get Clips has the clip, which can take Twitch up to a minute. */
@OptIn(ExperimentalCoroutinesApi::class)
class PostRepositoryTest {
    private var clip: Post? = null
    private var asked = 0
    private var offline = false
    private val source = object : PostSource by TwitchPostSource(FakeTwitchLogin().helix) {
        override suspend fun fetch(key: String): Post? {
            asked++
            if (offline) throw IOException("offline")
            return clip
        }
    }

    private fun TestScope.repository() = PostRepository(listOf(source), backgroundScope) { currentTime }

    @Test
    fun aClipJustMadeGetsItsCardWhenItsRowIsShownAgain() = runTest {
        val repository = repository()
        assertNull(repository.post(CLIP))
        clip = READY
        advanceTimeBy(30_000)
        assertNull("the empty answer holds for a minute", repository.post(CLIP))
        assertEquals(1, asked)
        advanceTimeBy(30_000)
        assertEquals("A title", repository.post(CLIP)?.text)
        advanceTimeBy(24 * 60 * 60_000L)
        assertEquals("A title", repository.post(CLIP)?.text)
        assertEquals(2, asked)
    }

    @Test
    fun aClipJustMadeGetsItsCardWhileItsRowStaysOnScreen() = runTest {
        val repository = repository()
        val shown = async { repository.postOnceMade(CLIP) }
        advanceTimeBy(20_000)
        val shownElsewhere = async { repository.postOnceMade(CLIP) }
        clip = READY
        assertEquals("A title", shown.await()?.text)
        assertEquals("A title", shownElsewhere.await()?.text)
        assertEquals(60_000L, currentTime)
        assertEquals(2, asked)
    }

    @Test
    fun aClipThatIsGoneIsAskedForTwiceAtMost() = runTest {
        val repository = repository()
        assertNull(repository.postOnceMade(CLIP))
        repeat(5) {
            advanceTimeBy(60 * 60_000L)
            assertNull(repository.postOnceMade(CLIP))
        }
        assertEquals(2, asked)
    }

    @Test
    fun aClipJustMadeIsAskedForAgainAfterAMomentWithoutANetwork() = runTest {
        val repository = repository()
        val shown = async { repository.postOnceMade(CLIP) }
        advanceTimeBy(30_000)
        offline = true
        assertNull(shown.await())
        assertTrue(repository.mayComeLater(CLIP))

        offline = false
        assertNull(repository.postOnceMade(CLIP))
        assertFalse("gone for good", repository.mayComeLater(CLIP))
    }

    @Test
    fun aVideoThatIsGoneIsNotWaitedFor() = runTest {
        val repository = repository()
        assertNull(repository.postOnceMade(PostLink(PostSite.Twitch, "video/1", "")))
        assertEquals(0L, currentTime)
    }

    private companion object {
        val CLIP = PostLink(PostSite.Twitch, "clip/AwkwardHelplessSalamanderSwiftRage", "")
        val READY = TwitchPosts.clip(HelixClip(id = "AwkwardHelplessSalamanderSwiftRage", title = "A title"), avatarUrl = null)
    }
}
