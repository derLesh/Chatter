package me.lesh.chatter.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mention inbox is kept in memory and written in batches. */
@OptIn(ExperimentalCoroutinesApi::class)
class MentionInboxTest {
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
    fun aMentionInTheBackgroundIsWrittenSoonAlsoWhileAReadOneWaits() = runTest {
        val store = CountingStore()
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope) { MutableStateFlow(false) }
        inbox.add(mention("first"), read = false, account = "1")
        advanceTimeBy(5_000)
        assertTrue("\"id\":\"first\"" in store.data.first()[mentionsKey].orEmpty())

        inbox.markAllRead()
        advanceTimeBy(30_000)
        assertEquals("what is only read can wait", 1, store.writes)
        inbox.add(mention("second"), read = false, account = "1")
        advanceTimeBy(5_000)
        assertTrue("\"id\":\"second\"" in store.data.first()[mentionsKey].orEmpty())
    }

    @Test
    fun mentionsAllNightAreWrittenAboutOnceAMinute() = runTest {
        val store = CountingStore()
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope) { MutableStateFlow(false) }
        repeat(60 * 12) {
            inbox.add(mention("$it"), read = false, account = "1")
            advanceTimeBy(5_000)
        }
        assertTrue("${store.writes} writes in an hour", store.writes in 55..65)

        advanceTimeBy(180_000)
        inbox.add(mention("later"), read = false, account = "1")
        advanceTimeBy(5_000)
        assertTrue("soon again after a quiet while", "\"id\":\"later\"" in store.data.first()[mentionsKey].orEmpty())
    }

    @Test
    fun savingNowWritesWithoutWaiting() = runTest {
        val store = CountingStore()
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope) { MutableStateFlow(false) }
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
        val store = MemoryStore()
        val inbox = MentionInboxRepository(store, account, backgroundScope) { MutableStateFlow(false) }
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

        inbox.saveNow().join()
        val again = MentionInboxRepository(store, account, backgroundScope) { MutableStateFlow(false) }
        runCurrent()
        assertEquals("saved before the process may end", 1, again.unreadCount.value)
    }

    @Test
    fun aMentionFromTheBackgroundIsWrittenSoonOnceTheAppIsOpened() = runTest {
        val store = CountingStore()
        val inFront = MutableStateFlow(false)
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope) { inFront }
        inbox.add(mention("away"), read = false, account = "1")
        advanceTimeBy(90_000)
        inbox.markAllRead()
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals("what is only read can wait in the background", 1, store.writes)

        inFront.value = true
        inbox.add(mention("open"), read = true, account = "1")
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(2, store.writes)
        assertTrue("\"id\":\"open\"" in store.data.first()[mentionsKey].orEmpty())
    }

    @Test
    fun theMentionsOfARemovedAccountAreGoneFromTheStoreToo() = runTest {
        val store = MemoryStore()
        val inbox = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope) { MutableStateFlow(false) }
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
    fun onlyTheNamedAccountsMentionsOfAChannelAreMarkedRead() = runTest {
        val active = MutableStateFlow("1")
        val inbox = MentionInboxRepository(MemoryStore(), active, backgroundScope)
        inbox.add(mention("one"), read = false, account = "1")
        inbox.add(mention("two"), read = false, account = "2")
        inbox.markChannelRead("forsen", account = "2")
        runCurrent()
        assertEquals(listOf(false), inbox.mentions.value.map { it.read })
        active.value = "2"
        runCurrent()
        assertEquals("read, but still there", listOf(true), inbox.mentions.value.map { it.read })
    }

    private fun copyOf(original: String, channel: String) = mention("$original-in-$channel").copy(channel = channel, sharedId = original)

    @Test
    fun aSharedMentionIsReadInItsOtherChannelAfterARestartToo() = runTest {
        val store = MemoryStore()
        val first = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope)
        first.add(copyOf("m", "forsen"), read = false, account = "1")
        first.addCopy(copyOf("m", "xqc"), read = false, account = "1")
        first.saveNow()
        runCurrent()

        val again = MentionInboxRepository(store, MutableStateFlow("1"), backgroundScope)
        runCurrent()
        assertEquals(1, again.unreadCount.value)
        assertEquals(listOf("m-in-forsen"), again.markChannelRead("xqc").map { it.id })
        runCurrent()
        assertEquals(0, again.unreadCount.value)
    }

    @Test
    fun aCopyReadsNoOtherAccountsMentionAndBringsNoDeletedOneBack() = runTest {
        val account = MutableStateFlow("1")
        val inbox = MentionInboxRepository(MemoryStore(), account, backgroundScope)
        inbox.add(copyOf("m", "forsen"), read = false, account = "2")
        inbox.addCopy(copyOf("m", "xqc"), read = true, account = "1")
        inbox.markRead(setOf("m"))
        runCurrent()
        assertEquals(emptyList<InboxMention>(), inbox.mentions.value)
        account.value = "2"
        runCurrent()
        assertEquals(1, inbox.unreadCount.value)
    }

    @Test
    fun aCopyLeavesAReadMentionRead() = runTest {
        val inbox = MentionInboxRepository(MemoryStore(), MutableStateFlow("1"), backgroundScope)
        inbox.add(copyOf("m", "forsen"), read = true, account = "1")
        inbox.addCopy(copyOf("m", "xqc"), read = false, account = "1")
        runCurrent()
        assertEquals(0, inbox.unreadCount.value)
    }
}
