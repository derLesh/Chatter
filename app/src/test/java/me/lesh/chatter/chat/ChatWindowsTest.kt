package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ChatWindowsTest {
    private val windows = ChatWindows()
    private val app = Any()
    private val bubble = Any()

    @Test
    fun aWindowLeavingWhileAnotherIsOpenDoesNotLookLikeNobodyIsThere() {
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        windows.setVisible(bubble, visible = true, channels = setOf("moondye7"))
        assertTrue(windows.anyVisible.value)

        windows.setVisible(app, visible = false, channels = setOf("forsen"))
        assertTrue("the bubble is still up", windows.anyVisible.value)

        windows.setVisible(bubble, visible = false, channels = setOf("moondye7"))
        assertFalse(windows.anyVisible.value)
    }

    @Test
    fun aChannelCountsAsWatchedWhileAnyWindowShowsIt() {
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        windows.setVisible(bubble, visible = true, channels = setOf("moondye7"))
        assertTrue(windows.isWatching("forsen"))
        assertTrue(windows.isWatching("moondye7"))
        assertFalse(windows.isWatching("xqc"))
    }

    @Test
    fun aWindowThatLeftIsNotWatchingAnything() {
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        windows.setVisible(app, visible = false, channels = setOf("forsen"))
        assertFalse(windows.isWatching("forsen"))
    }

    @Test
    fun aCoveredChatIsNotWatchedUntilItIsBack() {
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        windows.setCovered(app, true)
        assertFalse(windows.isWatching("forsen"))
        assertTrue("the app itself is still in front", windows.anyVisible.value)

        windows.setVisible(app, visible = false, channels = setOf("forsen"))
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        assertFalse("back in the settings", windows.isWatching("forsen"))

        windows.setCovered(app, false)
        assertTrue(windows.isWatching("forsen"))
    }

    @Test
    fun aBubbleKeepsWatchingWhileTheAppShowsItsSettings() {
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        windows.setVisible(bubble, visible = true, channels = setOf("forsen"))
        windows.setCovered(app, true)
        assertTrue(windows.isWatching("forsen"))
    }

    @Test
    fun theOtherWindowKeepsItsChannelWhenOneMovesOn() {
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        windows.setVisible(bubble, visible = true, channels = setOf("moondye7"))
        windows.setChannels(app, setOf("xqc"))
        assertFalse(windows.isWatching("forsen"))
        assertTrue("the bubble did not move", windows.isWatching("moondye7"))
        assertTrue(windows.isWatching("xqc"))
    }

    @Test
    fun aCombinedChatWatchesEveryOneOfItsChannels() {
        windows.setVisible(app, visible = true, channels = setOf("forsen", "xqc"))
        assertTrue(windows.isWatching("forsen"))
        assertTrue(windows.isWatching("xqc"))

        windows.setChannels(app, setOf("forsen"))
        assertFalse("the combined chat was left for a single channel", windows.isWatching("xqc"))
    }

    @Test
    fun onlyABubbleCountsAsBubbleVisible() {
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        assertFalse("the app's own window is no bubble", windows.bubbleVisible)

        windows.setVisible(bubble, visible = true, channels = setOf("moondye7"), inBubble = true)
        assertTrue(windows.bubbleVisible)

        windows.setVisible(bubble, visible = false, channels = setOf("moondye7"), inBubble = true)
        assertFalse(windows.bubbleVisible)
    }

    @Test
    fun aBubbleAloneIsNotTheApp() {
        windows.setVisible(bubble, visible = true, channels = setOf("moondye7"), inBubble = true)
        assertFalse(windows.appVisible.value)

        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        assertTrue(windows.appVisible.value)
    }

    @Test
    fun aBubbleTellsOfMentionsInItsOwnChannelOnly() {
        windows.setVisible(bubble, visible = true, channels = setOf("moondye7"), inBubble = true)
        assertTrue(windows.tellsOfMention("moondye7"))
        assertFalse("nothing in the bubble shows it", windows.tellsOfMention("forsen"))

        windows.setVisible(bubble, visible = false, channels = setOf("moondye7"), inBubble = true)
        assertFalse("the bubble is collapsed", windows.tellsOfMention("moondye7"))
    }

    @Test
    fun theAppTellsOfMentionsInEveryChannel() {
        windows.setVisible(app, visible = true, channels = setOf("moondye7"))
        assertTrue(windows.tellsOfMention("forsen"))
        assertTrue(windows.tellsOfWhisper(whispersInChat = false))
    }

    @Test
    fun aBubbleTellsOfAWhisperOnlyWhenItsChatShowsWhispers() {
        assertFalse("no window is open", windows.tellsOfWhisper(whispersInChat = true))

        windows.setVisible(bubble, visible = true, channels = setOf("moondye7"), inBubble = true)
        assertTrue(windows.tellsOfWhisper(whispersInChat = true))
        assertFalse(windows.tellsOfWhisper(whispersInChat = false))
    }

    @Test
    fun aWindowIsVisibleOnlyWhileItIsOnScreen() {
        windows.setVisible(app, visible = true, channels = setOf("forsen"))
        assertTrue(windows.isVisible(app))
        assertFalse(windows.isVisible(bubble))

        windows.setVisible(bubble, visible = true, channels = setOf("moondye7"), inBubble = true)
        assertTrue(windows.isVisible(bubble))

        windows.setVisible(bubble, visible = false, channels = setOf("moondye7"), inBubble = true)
        assertFalse(windows.isVisible(bubble))
        assertTrue(windows.isVisible(app))
    }

    @Test
    fun hiddenLongEnoughRunsOnceEachTime() = runTest {
        windows.setVisible(app, visible = true, channels = setOf("a"))
        var runs = 0
        backgroundScope.launch { windows.onceHiddenFor(60_000) { runs++ } }
        advanceTimeBy(1.hours)
        assertEquals("on screen", 0, runs)

        windows.setVisible(app, visible = false, channels = emptySet())
        advanceTimeBy(59.seconds)
        assertEquals(0, runs)
        advanceTimeBy(10.hours)
        assertEquals(1, runs)

        windows.setVisible(app, visible = true, channels = setOf("a"))
        runCurrent()
        windows.setVisible(app, visible = false, channels = emptySet())
        advanceTimeBy(61.seconds)
        assertEquals(2, runs)
    }

    @Test
    fun comingBackSoonCallsItOff() = runTest {
        var runs = 0
        backgroundScope.launch { windows.onceHiddenFor(60_000) { runs++ } }
        advanceTimeBy(59.seconds)
        windows.setVisible(app, visible = true, channels = setOf("a"))
        advanceTimeBy(1.hours)
        assertEquals(0, runs)
    }

    @Test
    fun aBubbleOverAnotherAppIsNotHidden() = runTest {
        windows.setVisible(app, visible = true, channels = setOf("a"))
        windows.setVisible(bubble, visible = true, channels = setOf("b"), inBubble = true)
        var runs = 0
        backgroundScope.launch { windows.onceHiddenFor(60_000) { runs++ } }
        windows.setVisible(app, visible = false, channels = emptySet())
        advanceTimeBy(1.hours)
        assertEquals(0, runs)
        windows.setVisible(bubble, visible = false, channels = emptySet())
        advanceTimeBy(61.seconds)
        assertEquals(1, runs)
    }
}
