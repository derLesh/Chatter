package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import me.lesh.chatter.testing.MemoryStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mention inbox is kept in memory and written in batches. */
@OptIn(ExperimentalCoroutinesApi::class)
class MentionInboxTest {
    /** Counts the writes that reach it. */
    private class CountingStore(private val store: DataStore<Preferences> = MemoryStore()) : DataStore<Preferences> by store {
        var writes = 0

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            writes++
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
        runCurrent()
        assertEquals(1, store.writes)

        advanceTimeBy(120_000)
        runCurrent()
        assertEquals("nothing changed since", 1, store.writes)
    }

    @Test
    fun mentionsReadInTheirNotificationStayInTheInboxOfThatAccountOnly() = runTest {
        val account = MutableStateFlow("1")
        val inbox = MentionInboxRepository(MemoryStore(), account, backgroundScope)
        inbox.add(mention("m"), read = false, account = "1")
        inbox.add(mention("elsewhere").copy(channel = "xqc"), read = false, account = "1")
        inbox.add(mention("other account"), read = false, account = "2")

        account.value = "2"
        inbox.markChannelRead("forsen", account = "1")
        runCurrent()
        assertEquals(1, inbox.unreadCount.value)
        account.value = "1"
        runCurrent()
        assertEquals(mapOf("m" to true, "elsewhere" to false), inbox.mentions.value.associate { it.id to it.read })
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
        runCurrent()

        val again = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope)
        runCurrent()
        assertEquals(listOf("m"), again.mentions.value.map { it.id })
    }
}
