package me.lesh.chatter.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MentionInboxRepository
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** A store on a phone without room: nothing throws, nothing is lost while the app runs. */
@OptIn(ExperimentalCoroutinesApi::class)
class KeepingStoreTest {
    private val a = intPreferencesKey("a")
    private val b = intPreferencesKey("b")

    private val file = MemoryStore(preferencesOf(a to 1))
    private val unsaved = UnsavedChanges()
    private val store = KeepingStore("test", file, unsaved)

    @Test
    fun aChangeThatCannotBeWrittenStaysInEffect() = runTest {
        file.full = true
        store.edit { it[a] = 2 }

        assertEquals(2, store.data.first()[a])
        assertEquals("the file has the old value", 1, file.data.first()[a])
        assertFalse(store.saved)
    }

    @Test
    fun theNextChangeWritesWhatWaits() = runTest {
        file.full = true
        store.edit { it[a] = 2 }
        store.edit { it[a] = it[a]!! + 1 }
        file.full = false
        store.edit { it[b] = 5 }

        assertEquals(preferencesOf(a to 3, b to 5), file.data.first())
        assertTrue(store.saved)
    }

    @Test
    fun tryingAgainWritesWhatWaits() = runTest {
        file.full = true
        store.edit { it[a] = 2 }
        unsaved.retry()
        assertEquals("still no room", 1, file.data.first()[a])
        assertEquals(2, store.data.first()[a])

        file.full = false
        unsaved.retry()
        assertEquals(2, file.data.first()[a])
    }

    @Test
    fun aChangeTakenBackLeavesNothingWaiting() = runTest {
        file.full = true
        store.edit { it[a] = 2 }
        store.edit { it[a] = 1 }
        assertTrue(store.saved)
        assertEquals(1, store.data.first()[a])
    }

    /** A setting must not jump back for a moment once there is room again. */
    @Test
    fun whoWatchesSeesEveryChangeAndNeverTheOldValueAgain() = runTest {
        val seen = mutableListOf<Int?>()
        backgroundScope.launch { store.data.map { it[a] }.toList(seen) }
        runCurrent()
        file.full = true
        store.edit { it[a] = 2 }
        runCurrent()
        file.full = false
        store.edit { it[a] = 3 }
        runCurrent()
        assertEquals(listOf(1, 2, 3), seen)
    }

    @Test
    fun onlyAChangeOfTheUserIsReported() = runTest {
        val told = mutableListOf<Unit>()
        backgroundScope.launch { unsaved.failures.toList(told) }
        runCurrent()
        val counting = MemoryStore().apply { full = true }
        KeepingStore("counts", counting, unsaved, tellUser = false).edit { it[a] = 1 }
        runCurrent()
        assertEquals(0, told.size)

        file.full = true
        store.edit { it[a] = 2 }
        runCurrent()
        assertEquals(1, told.size)

        unsaved.retry()
        runCurrent()
        assertEquals("trying again is not a change", 1, told.size)
    }

    /** DataStore finishes such a write; the change after it must not bring back what waited before. */
    @Test
    fun aWriteWhoseCallerIsGoneStillCounts() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slow = object : DataStore<Preferences> by file {
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) =
                file.updateData(transform).also { if (!file.full) gate.await() }
        }
        val store = KeepingStore("slow", slow, unsaved)
        file.full = true
        store.edit { it[a] = 2 }
        file.full = false
        val caller = launch { store.edit { it[a] = 3 } }
        runCurrent()
        caller.cancel()
        gate.complete(Unit)
        store.edit { it[b] = 1 }
        assertEquals(preferencesOf(a to 3, b to 1), file.data.first())
    }

    /** For a change acted on only once it is on the phone: it throws instead of keeping it. */
    @Test
    fun aSavedChangeThatCannotBeWrittenThrowsAndIsDropped() = runTest {
        val told = mutableListOf<Unit>()
        backgroundScope.launch { unsaved.failures.toList(told) }
        runCurrent()
        file.full = true
        store.edit { it[b] = 7 }
        runCurrent()
        val error = runCatching { store.updateSaved { it.toMutablePreferences().apply { this[a] = 2 } } }.exceptionOrNull()
        runCurrent()

        assertTrue(error is IOException)
        assertEquals("dropped, what waited before stays", preferencesOf(a to 1, b to 7), store.data.first())
        assertEquals(2, told.size)

        file.full = false
        store.updateSaved { it.toMutablePreferences().apply { this[a] = 3 } }
        assertEquals("written with what waited", preferencesOf(a to 3, b to 7), file.data.first())
        assertTrue(store.saved)
    }

    @Test
    fun otherErrorsStillThrow() = runTest {
        assertTrue(runCatching { store.edit { error("a bug") } }.exceptionOrNull() is IllegalStateException)
        assertTrue("not from writing", runCatching { store.edit { throw IOException("a bug") } }.exceptionOrNull() is IOException)

        val unreadable = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("unreadable") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = throw IOException("unreadable")
        }
        val store = KeepingStore("unreadable", unreadable, unsaved)
        assertTrue(runCatching { store.edit { it[a] = 1 } }.exceptionOrNull() is IOException)
        assertTrue(runCatching { store.data.first() }.exceptionOrNull() is IOException)
        assertTrue(store.saved)
    }

    /** The inbox saves on a timer: its loop has to live on, and everything that came meanwhile counts. */
    @Test
    fun theMentionInboxSavesOnceThereIsRoom() = runTest {
        val file = MemoryStore().apply { full = true }
        val inbox = MentionInboxRepository(KeepingStore("inbox", file, unsaved), MutableStateFlow("1"), backgroundScope)
        fun mention(id: String) =
            ChatItem(id = id, channel = "c", kind = MessageKind.Chat, timestamp = 0, login = "a", text = "hi")
        inbox.add(mention("first"), read = false, account = "1")
        testScheduler.advanceTimeBy(5_000)
        assertNull(file.data.first().asMap().values.firstOrNull())

        file.full = false
        inbox.add(mention("second"), read = false, account = "1")
        testScheduler.advanceTimeBy(5_000)
        val stored = file.data.first().asMap().values.single().toString()
        assertTrue("first" in stored && "second" in stored)
    }
}
