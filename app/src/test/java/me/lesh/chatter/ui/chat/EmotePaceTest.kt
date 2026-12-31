package me.lesh.chatter.ui.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** How emotes move, by how long ago the chat was touched. */
@OptIn(ExperimentalCoroutinesApi::class)
class EmotePaceTest {
    private val paces = mutableListOf<Pair<Long, EmotePace>>()

    private fun TestScope.opened(slowWhenIdle: Boolean = true): ChatActivity {
        val activity = ChatActivity { currentTime }
        collectPaces(activity, slowWhenIdle)
        return activity
    }

    private fun TestScope.collectPaces(activity: ChatActivity, slowWhenIdle: Boolean = true) = backgroundScope.launch {
        emotePaces(activity, slowWhenIdle).collect { paces += currentTime to it }
    }.also { runCurrent() }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun anUntouchedChatComesToRestAndSlowsDownAfterThreeMinutes() = runTest {
        opened()
        advance(3_600_000)
        assertEquals(listOf(0L to EmotePace.Own, 3_000L to EmotePace.Rest, 180_000L to EmotePace.Idle), paces)
    }

    @Test
    fun withTheSettingOffItRestsButNeverSlowsDown() = runTest {
        val activity = opened(slowWhenIdle = false)
        advance(3_600_000)
        activity.note()
        advance(1)
        assertEquals(listOf(EmotePace.Own, EmotePace.Rest, EmotePace.Own), paces.map { it.second })
    }

    @Test
    fun aMovingFingerKeepsItFromResting() = runTest {
        val activity = opened()
        repeat(20) {
            advance(500)
            activity.note()
        }
        advance(2_999)
        assertEquals(listOf(0L to EmotePace.Own), paces)
        advance(1)
        assertEquals(13_000L to EmotePace.Rest, paces.last())
    }

    @Test
    fun aTouchAtRestStartsBothWaitsAgain() = runTest {
        val activity = opened()
        advance(170_000)
        activity.note()
        advance(179_999)
        assertEquals(listOf(170_000L to EmotePace.Own, 173_000L to EmotePace.Rest), paces.takeLast(2))
        advance(1)
        assertEquals(350_000L to EmotePace.Idle, paces.last())
    }

    @Test
    fun aTouchWakesAnIdleChatAtOnce() = runTest {
        val activity = opened()
        advance(600_000)
        activity.note()
        runCurrent()
        assertEquals(600_000L to EmotePace.Own, paces.last())
    }

    @Test
    fun comingBackToAChatLeftAtRestStartsAtRest() = runTest {
        val activity = ChatActivity { currentTime }
        val front = collectPaces(activity)
        advance(10_000)
        front.cancel()
        advance(60_000)
        paces.clear()
        collectPaces(activity)
        assertEquals(listOf(70_000L to EmotePace.Rest), paces)
    }

    @Test
    fun aChatLeftWhileIdleLeavesEmotesElsewhereTheirOwnPace() = runTest {
        assertEquals(listOf("Own", "Rest", "Idle", "stop", "Own"), callsForAChatLeftAfter(200_000))
    }

    @Test
    fun aChatLeftAtRestLeavesEmotesElsewhereTheirOwnPace() = runTest {
        assertEquals(listOf("Own", "Rest", "stop", "Own"), callsForAChatLeftAfter(10_000))
    }

    private fun TestScope.callsForAChatLeftAfter(ms: Long): List<String> {
        val calls = mutableListOf<String>()
        val activity = ChatActivity { currentTime }
        val front = backgroundScope.launch {
            emotePaces(activity, slowWhenIdle = true).setUntilLeft({ calls += it.name }, { calls += "stop" })
        }
        advance(ms)
        front.cancel()
        advance(1)
        return calls
    }
}
