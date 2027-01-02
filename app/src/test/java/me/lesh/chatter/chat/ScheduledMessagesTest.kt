package me.lesh.chatter.chat

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Planned messages against a clock the test moves. */
class ScheduledMessagesTest {
    private class FakeStore : ScheduledStore {
        val state = MutableStateFlow<List<ScheduledMessage>>(emptyList())
        override val messages = state

        /** How long writing the list takes. Like DataStore, one write at a time. */
        var writeMs = 0L
        private val writing = Mutex()

        /** Makes [updateSaved] fail, after running this in its place, e.g. what happens meanwhile. */
        var failSaved: (() -> Unit)? = null

        override suspend fun update(change: (List<ScheduledMessage>) -> List<ScheduledMessage>) = writing.withLock {
            delay(writeMs)
            state.update(change)
        }

        override suspend fun updateSaved(change: (List<ScheduledMessage>) -> List<ScheduledMessage>) {
            val failing = failSaved ?: return update(change)
            writing.withLock { change(state.value) }
            failing()
            throw IOException("No space left on device")
        }
    }

    private val store = FakeStore()
    private val delivered = mutableListOf<String>()
    private val deliveredIds = mutableListOf<String>()
    private var answer: SendResult = SendResult.Ok
    private var whileDelivering: suspend (ScheduledMessage) -> Unit = {}
    private val alarms = mutableListOf<Long?>()

    private fun TestScope.scheduler() = ScheduledMessages(
        store,
        backgroundScope,
        deliver = { message, _ ->
            delivered += message.text
            deliveredIds += message.id
            whileDelivering(message)
            answer
        },
        alarm = { alarms += it },
        now = { testScheduler.currentTime },
    ).also { it.start() }

    @Test
    fun sendsAtItsTimeAndNotBefore() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 60_000)
        advanceTimeBy(59_999)
        runCurrent()
        assertEquals(emptyList<String>(), delivered)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("hello"), delivered)
        assertEquals(emptyList<ScheduledMessage>(), store.state.value)
    }

    @Test
    fun sendsInTheOrderPlanned() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "second", replyTo = null, sendAt = 2_000)
        scheduled.add("me", "forsen", "first", replyTo = null, sendAt = 1_000)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(listOf("first", "second"), delivered)
    }

    @Test
    fun oneThatCannotGoOutComesBackFailed() = runTest {
        answer = SendResult.NotConnected
        val scheduled = scheduler()
        val failures = mutableListOf<ScheduledMessage>()
        backgroundScope.launch { scheduled.failures.collect { failures += it } }
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf(true), store.state.value.map { it.failed })
        assertEquals(listOf("hello"), failures.map { it.text })
    }

    @Test
    fun oneFoundLongAfterItsTimeIsNotSent() = runTest {
        advanceTimeBy(ScheduledMessages.MISSED_AFTER_MS + 60_000)
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "good morning", replyTo = null, sendAt = 0)
        runCurrent()
        assertEquals(emptyList<String>(), delivered)
        assertEquals(listOf(true), store.state.value.map { it.failed })
    }

    @Test
    fun oneTwitchRefusesComesBackFailed() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        advanceTimeBy(1_500)
        runCurrent()
        scheduled.onRefused(Refusal("forsen", deliveredIds.single()))
        runCurrent()
        assertEquals(listOf("hello"), store.state.value.filter { it.failed }.map { it.text })
    }

    @Test
    fun oneRefusedWhileTheListIsWrittenComesBackFailed() = runTest {
        val scheduled = scheduler()
        val failures = mutableListOf<ScheduledMessage>()
        backgroundScope.launch { scheduled.failures.collect { failures += it } }
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        store.writeMs = 100
        // Marked as sending until 1100, then sent, then taken off the list until 1200.
        advanceTimeBy(1_150)
        runCurrent()
        scheduled.onRefused(Refusal("forsen", deliveredIds.single()))
        advanceTimeBy(1_000)
        assertEquals(listOf(true to false), store.state.value.map { it.failed to it.sending })
        assertEquals(listOf("hello"), failures.map { it.text })
    }

    /** The answer can be faster than the send's own way back. */
    @Test
    fun oneRefusedBeforeTheSendReturnsComesBackFailed() = runTest {
        val scheduled = scheduler()
        whileDelivering = { message ->
            scheduled.onRefused(Refusal("forsen", message.id))
            delay(50)
        }
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        advanceTimeBy(2_000)
        assertEquals(listOf("hello"), store.state.value.filter { it.failed && !it.sending }.map { it.text })
    }

    @Test
    fun severalDueWhileOfflineShareOneWait() = runTest {
        store.state.value = List(5) { ScheduledMessage("$it", "me", "forsen", "message $it", sendAt = 0) }
        val scheduled = ScheduledMessages(
            store,
            backgroundScope,
            deliver = { _, maxWaitMs ->
                delay(maxWaitMs)
                SendResult.NotConnected
            },
            alarm = {},
            now = { testScheduler.currentTime },
        )
        scheduled.sendDue()
        assertEquals(ScheduledMessages.MAX_WAIT_MS, testScheduler.currentTime)
        assertEquals(List(5) { true }, store.state.value.map { it.failed })
    }

    /** The user wrote something by hand right after, and Twitch refused that one. */
    @Test
    fun aRefusalOfAnotherMessageLeavesItSent() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        advanceTimeBy(1_500)
        runCurrent()
        scheduled.onRefused(Refusal("forsen", "typed-by-hand"))
        runCurrent()
        assertEquals(emptyList<ScheduledMessage>(), store.state.value)
    }

    /** The process ended while it went out: whether Twitch got it is unknown, so it is not sent again. */
    @Test
    fun oneCaughtMidSendComesBackFailedAndUnsent() = runTest {
        store.state.value = listOf(ScheduledMessage("id", "me", "forsen", "hello", sendAt = 0, sending = true))
        scheduler()
        runCurrent()
        assertEquals(emptyList<String>(), delivered)
        assertEquals(listOf(true to false), store.state.value.map { it.failed to it.sending })
    }

    /** Taken back by the user while the sending mark failed: failing the others must not bring it back. */
    @Test
    fun oneTakenWhileItsMarkFailsStaysGone() = runTest {
        advanceTimeBy(ScheduledMessages.MISSED_AFTER_MS + 60_000)
        store.state.value = listOf(
            ScheduledMessage("taken", "me", "forsen", "taken back", sendAt = 0),
            ScheduledMessage("late", "me", "forsen", "too late", sendAt = 0),
        )
        val scheduled = ScheduledMessages(store, backgroundScope, deliver = { _, _ -> answer }, alarm = {}, now = { testScheduler.currentTime })
        val failures = mutableListOf<ScheduledMessage>()
        backgroundScope.launch { scheduled.failures.collect { failures += it } }
        runCurrent()
        store.failSaved = { store.state.update { all -> all.filterNot { it.id == "taken" } } }
        scheduled.sendDue()
        runCurrent()
        assertEquals(listOf("late" to true), store.state.value.map { it.id to it.failed })
        assertEquals(listOf("late"), failures.map { it.id })
    }

    @Test
    fun oneWhoseMarkFailsIsTriedAgainAMinuteLater() = runTest {
        val scheduled = scheduler()
        store.failSaved = {}
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        advanceTimeBy(1_000)
        runCurrent()
        store.failSaved = null
        advanceTimeBy(ScheduledMessages.RETRY_MS - 1)
        runCurrent()
        assertEquals("not before the minute is up", emptyList<String>(), delivered)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("hello"), delivered)
        assertEquals(emptyList<ScheduledMessage>(), store.state.value)
    }

    /** Taken back in memory only, it would still go out after a restart. */
    @Test
    fun oneWhoseTakingBackCannotBeSavedStaysPlanned() = runTest {
        store.state.value = listOf(ScheduledMessage("id", "me", "forsen", "hello", sendAt = 60_000))
        val scheduled = ScheduledMessages(store, backgroundScope, deliver = { _, _ -> answer }, alarm = {})
        store.failSaved = {}
        assertNull(scheduled.take("id"))
        assertEquals(listOf("id"), store.state.value.map { it.id })
    }

    @Test
    fun oneGoingOutCannotBeTaken() = runTest {
        store.state.value = listOf(ScheduledMessage("id", "me", "forsen", "hello", sendAt = 0, sending = true))
        assertNull(ScheduledMessages(store, backgroundScope, deliver = { _, _ -> answer }, alarm = {}).take("id"))
        assertEquals(1, store.state.value.size)
    }

    @Test
    fun aLateRefusalIsAboutSomethingElse() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        advanceTimeBy(1_500)
        runCurrent()
        advanceTimeBy(30_000)
        scheduled.onRefused(Refusal("forsen", deliveredIds.single()))
        runCurrent()
        assertEquals(emptyList<ScheduledMessage>(), store.state.value)
    }

    @Test
    fun aTakenMessageIsNotSent() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        runCurrent()
        val id = store.state.value.single().id
        assertEquals("hello", scheduled.take(id)?.text)
        assertNull(scheduled.take(id))
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(emptyList<String>(), delivered)
    }

    @Test
    fun theAlarmFollowsTheNextMessage() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 5_000)
        runCurrent()
        assertEquals(5_000L, alarms.last())
        advanceTimeBy(6_000)
        runCurrent()
        assertNull(alarms.last())
    }

    @Test
    fun aFarAlarmIsSetEarlySoAMovedOneStillComesInTime() {
        val now = 1_000_000L
        val wake = ScheduledMessages.wakeAt(now + 70_000, now)
        assertEquals(now + 40_000, wake)
        // Android moves an alarm back by at most three quarters of the time until it.
        assertTrue(wake + (wake - now) * 3 / 4 <= now + 70_000)
        assertEquals(now + 8_000, ScheduledMessages.wakeAt(now + 8_000, now))
    }

    @Test
    fun aTimeOfDayIsTheNextOneOnTheClock() {
        val zone = ZoneId.of("Europe/Berlin")
        val now = ZonedDateTime.of(2026, 11, 6, 21, 30, 15, 0, zone).toInstant().toEpochMilli()
        assertEquals(
            ZonedDateTime.of(2026, 11, 6, 22, 0, 0, 0, zone).toInstant().toEpochMilli(),
            ScheduledMessages.nextAt(22, 0, now, zone),
        )
        assertEquals(
            ZonedDateTime.of(2026, 11, 7, 7, 0, 0, 0, zone).toInstant().toEpochMilli(),
            ScheduledMessages.nextAt(7, 0, now, zone),
        )
        // The minute that is running now has begun already.
        assertEquals(
            ZonedDateTime.of(2026, 11, 7, 21, 30, 0, 0, zone).toInstant().toEpochMilli(),
            ScheduledMessages.nextAt(21, 30, now, zone),
        )
    }

    @Test
    fun aTimeTheClockShowsTwiceIsPickedTheSecondTimeToo() {
        val zone = ZoneId.of("Europe/Berlin")
        // 02:10 after the clocks went back.
        val now = ZonedDateTime.ofLocal(LocalDateTime.of(2026, 10, 25, 2, 10), zone, ZoneOffset.ofHours(1)).toInstant().toEpochMilli()
        assertEquals(now + 20 * 60_000, ScheduledMessages.nextAt(2, 30, now, zone))
    }

    @Test
    fun aMessagePutBackGoesOutAsPlanned() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        runCurrent()
        scheduled.putBack(scheduled.take(store.state.value.single().id)!!)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf("hello"), delivered)
    }

    @Test
    fun anAccountTakenOffThePhoneTakesItsMessagesAlong() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "mine", replyTo = null, sendAt = 5_000)
        scheduled.add("other", "forsen", "theirs", replyTo = null, sendAt = 9_000)
        runCurrent()
        scheduled.forget(setOf("me"))
        runCurrent()
        assertEquals(listOf("theirs"), store.state.value.map { it.text })
        assertEquals(9_000L, alarms.last())
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(listOf("theirs"), delivered)
    }

    @Test
    fun oneForgottenWhileItGoesOutDoesNotComeBackFailed() = runTest {
        answer = SendResult.NotConnected
        val scheduled = scheduler()
        val failures = mutableListOf<ScheduledMessage>()
        backgroundScope.launch { scheduled.failures.collect { failures += it } }
        whileDelivering = { scheduled.forget(setOf("me")) }
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf("hello"), delivered)
        assertEquals(emptyList<ScheduledMessage>(), store.state.value)
        assertEquals(emptyList<ScheduledMessage>(), failures)
    }

    @Test
    fun aRefusalAfterTheAccountIsGoneBringsNothingBack() = runTest {
        val scheduled = scheduler()
        scheduled.add("me", "forsen", "hello", replyTo = null, sendAt = 1_000)
        advanceTimeBy(1_500)
        runCurrent()
        scheduled.forget(setOf("me"))
        scheduled.onRefused(Refusal("forsen", deliveredIds.single()))
        runCurrent()
        assertEquals(emptyList<ScheduledMessage>(), store.state.value)
    }
}
