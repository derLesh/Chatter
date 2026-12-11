package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.storage.KeepingStore
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Planned messages on a phone whose storage fills up, written to a real [KeepingStore]. A restart
 * is a new store and scheduler on the same file: what was only in memory is gone.
 */
class ScheduledMessagesStorageTest {
    private val file = MemoryStore()
    private var writes = 0
    private val counted = object : DataStore<Preferences> by file {
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            writes++
            return file.updateData(transform)
        }
    }
    private val sent = mutableListOf<String>()
    private var whileDelivering: () -> Unit = {}

    private inner class Process(scope: TestScope) {
        val unsaved = UnsavedChanges()
        val store = PreferencesScheduledStore(KeepingStore("scheduled_messages", counted, unsaved))
        val failures = mutableListOf<ScheduledMessage>()
        val scheduled = ScheduledMessages(
            store, scope.backgroundScope,
            deliver = { message, _ ->
                sent += message.id
                whileDelivering()
                SendResult.Ok
            },
            alarm = {},
            now = { scope.testScheduler.currentTime + 100 },
        )

        init {
            scope.backgroundScope.launch { scheduled.failures.collect { failures += it } }
        }
    }

    private suspend fun Process.stored() = store.messages.first().map { it.failed to it.sending }

    /** Sent with the mark in memory only, it would go out again after a restart. */
    @Test
    fun oneWhoseSendingMarkCannotBeSavedWaitsAsPlanned() = runTest {
        val process = Process(this)
        process.scheduled.add("me", "c", "hello", replyTo = null, sendAt = 100)
        file.full = true
        process.scheduled.sendDue()
        runCurrent()
        assertEquals(emptyList<String>(), sent)
        assertEquals("not failed: a restart could still send it", listOf(false to false), process.stored())
        assertEquals(emptyList<ScheduledMessage>(), process.failures)

        file.full = false
        process.scheduled.sendDue()
        assertEquals(1, sent.size)
    }

    /** It never went out, so after a restart it goes out once, as planned. */
    @Test
    fun diskFullDuringDelivery() = runTest {
        val first = Process(this)
        first.scheduled.add("me", "c", "hello", replyTo = null, sendAt = 100)
        file.full = true
        first.scheduled.sendDue()
        file.full = false
        Process(this).scheduled.sendDue()
        assertEquals(1, sent.size)
    }

    /** Failed in memory only when too late; a restart then finds it too late as well and does not send it. */
    @Test
    fun oneReportedFailedIsNotSentAfterARestart() = runTest {
        val first = Process(this)
        first.scheduled.add("me", "c", "hello", replyTo = null, sendAt = 100)
        file.full = true
        advanceTimeBy(ScheduledMessages.MISSED_AFTER_MS + 1)
        first.scheduled.sendDue()
        runCurrent()
        assertEquals(listOf("hello"), first.failures.map { it.text })
        assertEquals(listOf(true to false), first.stored())

        file.full = false
        val second = Process(this)
        second.scheduled.start()
        runCurrent()
        second.scheduled.sendDue()
        runCurrent()
        assertEquals(emptyList<String>(), sent)
        assertEquals(listOf(true to false), second.stored())
    }

    /** Taken back while it waits for another try: refused while that cannot be saved, for good once it can. */
    @Test
    fun takingBackWhileItWaitsForRoomIsSavedOrRefused() = runTest {
        val first = Process(this)
        first.scheduled.add("me", "c", "hello", replyTo = null, sendAt = 100)
        val id = first.store.messages.first().single().id
        file.full = true
        first.scheduled.sendDue()
        assertNull("only in memory, a restart would still send it", first.scheduled.take(id))
        assertEquals(listOf(false to false), first.stored())

        file.full = false
        assertEquals("hello", first.scheduled.take(id)?.text)
        Process(this).scheduled.sendDue()
        first.scheduled.sendDue()
        assertEquals(emptyList<String>(), sent)
    }

    /** Sent, but the room ran out before it could be taken off the list: it must not go out again. */
    @Test
    fun oneSentButNotTakenOffIsNotSentAgainAfterARestart() = runTest {
        val first = Process(this)
        first.scheduled.add("me", "c", "hello", replyTo = null, sendAt = 100)
        whileDelivering = { file.full = true }
        first.scheduled.sendDue()
        whileDelivering = {}
        file.full = false

        val second = Process(this)
        second.scheduled.start()
        runCurrent()
        second.scheduled.sendDue()
        assertEquals(1, sent.size)
        assertEquals("whether Twitch got it is unknown", listOf(true to false), second.stored())
    }

    /** Tried once a minute while the storage stays full, then given up once too late. */
    @Test
    fun aFullStorageIsNotTriedOverAndOver() = runTest {
        val process = Process(this)
        process.scheduled.start()
        process.scheduled.add("me", "c", "hello", replyTo = null, sendAt = 1_000)
        file.full = true
        advanceTimeBy(60 * 60_000L)
        runCurrent()
        val writesInTheFirstHour = writes
        assertTrue("$writesInTheFirstHour writes", writesInTheFirstHour <= 2 * ScheduledMessages.MISSED_AFTER_MS / ScheduledMessages.RETRY_MS + 4)
        advanceTimeBy(60 * 60_000L)
        runCurrent()
        assertEquals("nothing after it failed", writesInTheFirstHour, writes)
        assertEquals(emptyList<String>(), sent)
        assertEquals(1, process.failures.size)
    }

    @Test
    fun withRoomItGoesOutOnceAndLeavesTheList() = runTest {
        val process = Process(this)
        process.scheduled.add("me", "c", "hello", replyTo = null, sendAt = 100)
        process.scheduled.sendDue()
        Process(this).scheduled.sendDue()
        assertEquals(1, sent.size)
        assertEquals(emptyList<Pair<Boolean, Boolean>>(), process.stored())
    }
}
