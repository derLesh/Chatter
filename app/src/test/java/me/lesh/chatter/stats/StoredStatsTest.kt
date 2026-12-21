package me.lesh.chatter.stats

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Years of counts must survive a start that cannot read them. */
@OptIn(ExperimentalCoroutinesApi::class)
class StoredStatsTest {
    /** Holds a write until [open], so the test can cancel the caller while the worker is inside it. */
    private class HeldStore(private val store: MemoryStore) : DataStore<Preferences> by store {
        var writing = CompletableDeferred<Unit>()
        var open = CompletableDeferred<Unit>()

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            writing.complete(Unit)
            open.await()
            return store.updateData(transform)
        }
    }

    private val key = stringPreferencesKey("stats")

    /** What a newer version or a bug might leave behind. */
    private val unreadable = """{"sent":"many"}"""

    private fun TestScope.started(store: DataStore<Preferences>, inFront: MutableStateFlow<Boolean> = MutableStateFlow(true)) =
        StatsRepository(store, backgroundScope).also {
            it.start(inFront)
            runCurrent()
        }

    private suspend fun stored(store: DataStore<Preferences>) = store.data.first()[key]

    @Test
    fun unreadableStatsAreNeverWrittenOver() = runTest {
        val store = MemoryStore(preferencesOf(key to unreadable))
        val stats = started(store)
        stats.countSent("forsen", emptyList(), emptyList())
        stats.countMention(null)
        stats.saveNow()
        testScheduler.advanceTimeBy(60 * 60_000L)
        runCurrent()

        assertEquals(unreadable, stored(store))
        assertEquals("still counted while the app runs", 1L, stats.stats.value.sent)
    }

    @Test
    fun aResetStartsOverAndSavesAgain() = runTest {
        val store = MemoryStore(preferencesOf(key to unreadable))
        val stats = started(store)
        stats.reset()
        stats.countSent("forsen", emptyList(), emptyList())
        stats.saveNow()

        val saved = AppJson.decodeFromString<Stats>(stored(store)!!)
        assertEquals(1L, saved.sent)
        assertTrue(saved.since > 0)
    }

    @Test
    fun readableStatsCountOn() = runTest {
        val store = MemoryStore(preferencesOf(key to AppJson.encodeToString(Stats(sent = 41, since = 1))))
        val stats = started(store)
        stats.countSent("forsen", emptyList(), emptyList())
        stats.saveNow()

        assertEquals(42L, AppJson.decodeFromString<Stats>(stored(store)!!).sent)
    }

    @Test
    fun theFirstStartWritesNewStats() = runTest {
        val store = MemoryStore()
        started(store)
        assertTrue(AppJson.decodeFromString<Stats>(stored(store)!!).since > 0)
    }

    @Test
    fun leavingTheScreenSavesWithoutWaitingForTheTimer() = runTest {
        val store = MemoryStore()
        val inFront = MutableStateFlow(true)
        val stats = started(store, inFront)
        stats.countSent("forsen", emptyList(), emptyList())
        assertEquals(0L, AppJson.decodeFromString<Stats>(stored(store)!!).sent)

        inFront.value = false
        runCurrent()
        assertEquals(1L, AppJson.decodeFromString<Stats>(stored(store)!!).sent)
    }

    @Test
    fun savingNowWaitsForTheWriteAndSurvivesItsCallerBeingCancelled() = runTest {
        val store = HeldStore(MemoryStore(preferencesOf(key to AppJson.encodeToString(Stats(sent = 41, since = 1)))))
        val stats = StatsRepository(store, backgroundScope)
        stats.start(MutableStateFlow(true))
        store.open.complete(Unit)
        runCurrent()
        store.writing = CompletableDeferred<Unit>()
        store.open = CompletableDeferred<Unit>()
        stats.countSent("forsen", emptyList(), emptyList())

        val caller = launch { stats.saveNow() }
        store.writing.await()
        caller.cancelAndJoin()
        store.open.complete(Unit)
        runCurrent()

        assertEquals(42L, AppJson.decodeFromString<Stats>(stored(store)!!).sent)
    }
}
