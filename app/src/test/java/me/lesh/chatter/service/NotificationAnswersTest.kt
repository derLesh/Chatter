package me.lesh.chatter.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationAnswersTest {
    private fun TestScope.answers() = NotificationAnswers(backgroundScope, elapsed = { currentTime })

    /** What an answer does without a network: wait for one as long as it may. */
    private suspend fun waitForNetwork(maxWaitMs: Long) = delay(maxWaitMs)

    @Test
    fun withoutANetworkTheBroadcastClosesInTimeAndTheAnswerGoesOn() = runTest {
        var closedAt: Long? = null
        var failedAt: Long? = null
        answers().send({ closedAt = currentTime }) {
            waitForNetwork(it)
            failedAt = currentTime
        }

        advanceTimeBy(ANDROID_GIVES_A_BROADCAST_MS)
        assertTrue("still open after ten seconds", closedAt != null)
        assertEquals(null, failedAt)

        advanceTimeBy(ANDROID_FREEZES_AFTER_MS)
        assertTrue("frozen before the notification said so", failedAt!! < closedAt!! + ANDROID_FREEZES_AFTER_MS)
    }

    @Test
    fun theBroadcastClosesOnceTheAnswerIsSent() = runTest {
        val closedAt = mutableListOf<Long>()
        answers().send({ closedAt += currentTime }) { delay(300) }

        advanceTimeBy(60_000)
        assertEquals(listOf(300L), closedAt)
    }

    @Test
    fun aSecondAnswerGoesOutAfterTheFirst() = runTest {
        val connected = CompletableDeferred<Unit>()
        val sent = mutableListOf<String>()
        val answers = answers()
        answers.send({}) {
            connected.await()
            delay(100)
            sent += "first"
        }
        advanceTimeBy(7_000)
        answers.send({}) {
            connected.await()
            sent += "second"
        }
        runCurrent()

        connected.complete(Unit)
        advanceTimeBy(1_000)
        assertEquals(listOf("first", "second"), sent)
    }

    @Test
    fun waitingForTheFirstAnswerCountsAsWaiting() = runTest {
        val failedAt = mutableListOf<Long>()
        val answers = answers()
        repeat(2) {
            answers.send({}) { left ->
                waitForNetwork(left)
                failedAt += currentTime
            }
            advanceTimeBy(7_000)
        }

        advanceTimeBy(60_000)
        assertEquals("each fails 15 seconds after it was typed", listOf(15_000L, 22_000L), failedAt)
    }

    private companion object {
        /** https://developer.android.com/topic/performance/vitals/anr#broadcast-receiver */
        const val ANDROID_GIVES_A_BROADCAST_MS = 10_000L

        /** freezer_debounce_timeout of Android 14 and later. */
        const val ANDROID_FREEZES_AFTER_MS = 10_000L
    }
}
