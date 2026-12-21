package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mention inbox is kept in memory and written in batches. */
@OptIn(ExperimentalCoroutinesApi::class)
class MentionInboxTest {
    /** Counts the writes that reach it, and can hold one until [open] is called. */
    private class CountingStore(private val store: DataStore<Preferences> = MemoryStore()) : DataStore<Preferences> by store {
        var writes = 0
        val writing = CompletableDeferred<Unit>()
        val open = CompletableDeferred<Unit>()
        var held = false

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            writes++
            if (held) {
                writing.complete(Unit)
                open.await()
            }
            return store.updateData(transform)
        }
    }

    private val mentionsKey = stringPreferencesKey("inbox_mentions")

    private fun mention(id: String, at: Long = 0) =
        ChatItem(id = id, channel = "forsen", kind = MessageKind.Chat, timestamp = at, login = "a", text = "@lukas")

    @Test
    fun aBurstOfMentionsIsWrittenOnce() = runTest {
        val store = CountingStore()
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope)
        repeat(20) { inbox.add(mention("$it"), read = false, account = "1") }
        runCurrent()
        assertEquals("shown at once", 20, inbox.mentions.value.size)
        assertEquals("not written yet", 0, store.writes)

        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, store.writes)
        assertTrue(store.data.first()[mentionsKey].orEmpty().contains("\"id\":\"19\""))
    }

    @Test
    fun aMentionThatComesLateIsPutWhereItWasWritten() = runTest {
        val inbox = MentionInboxRepository(MemoryStore(), MutableStateFlow("1"), backgroundScope)
        listOf(10L, 30L, 20L, 5L, 20L).forEach { inbox.add(mention("$it", at = it), read = false, account = "1") }
        runCurrent()
        assertEquals(listOf("30", "20", "10", "5"), inbox.mentions.value.map { it.id })
    }

    @Test
    fun savingNowWritesWithoutWaiting() = runTest {
        val store = CountingStore()
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope) { false }
        inbox.add(mention("m"), read = false, account = "1")
        inbox.saveNow()
        assertEquals(1, store.writes)

        advanceTimeBy(120_000)
        runCurrent()
        assertEquals("nothing changed since", 1, store.writes)
    }

    @Test
    fun theMentionsOfARemovedAccountAreGoneFromTheStoreToo() = runTest {
        val store = MemoryStore()
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope) { false }
        inbox.add(mention("m"), read = false, account = "1")
        inbox.add(mention("n"), read = false, account = "2")
        inbox.forget(setOf("1"))

        val again = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope)
        runCurrent()
        assertEquals(emptyList<String>(), again.mentions.value.map { it.id })
        val other = MentionInboxRepository(store, MutableStateFlow("2"), backgroundScope)
        runCurrent()
        assertEquals(listOf("n"), other.mentions.value.map { it.id })
    }

    @Test
    fun aStoredInboxIsReadBack() = runTest {
        val store = MemoryStore()
        val first = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope)
        first.add(mention("m"), read = false, account = "1")
        first.saveNow()

        val again = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope)
        runCurrent()
        assertEquals(listOf("m"), again.mentions.value.map { it.id })
    }

    @Test
    fun savingNowWaitsForTheWriteAndSurvivesItsCallerBeingCancelled() = runTest {
        val store = CountingStore().apply { held = true }
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope) { false }
        inbox.add(mention("m"), read = false, account = "1")
        val caller = launch { inbox.saveNow() }
        store.writing.await()
        assertEquals(0, store.data.first()[mentionsKey]?.let { 1 } ?: 0)

        caller.cancelAndJoin()
        store.open.complete(Unit)
        runCurrent()
        assertTrue(store.data.first()[mentionsKey].orEmpty().contains("\"id\":\"m\""))
    }

    @Test
    fun aMentionForAnAccountRemovedWhileItWaitedIsNotInserted() = runTest {
        val accounts = MutableStateFlow(listOf("1"))
        val removed = MutableStateFlow(emptySet<String>())
        val inbox = MentionInboxRepository(MemoryStore(), MutableStateFlow("1"), backgroundScope, accounts, removed)
        accounts.value = emptyList()

        inbox.add(mention("late"), read = false, account = "1")
        runCurrent()
        assertEquals(emptyList<InboxMention>(), inbox.mentions.value)
    }

    @Test
    fun aMentionThatCannotBeDeletedStaysForRetry() = runTest {
        val file = MemoryStore()
        val inbox = MentionInboxRepository(file, MutableStateFlow("1"), backgroundScope)
        inbox.add(mention("private"), read = false, account = "1")
        inbox.saveNow()
        file.full = true

        assertFalse(inbox.forget(setOf("1")))
        assertEquals(listOf("private"), inbox.mentions.value.map { it.id })

        file.full = false
        assertTrue(inbox.forget(setOf("1")))
        inbox.mentions.first { it.isEmpty() }
        assertEquals(emptyList<InboxMention>(), inbox.mentions.value)
        assertFalse(file.data.first()[mentionsKey].orEmpty().contains("private"))
    }
}
