package me.lesh.chatter.stats

import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
    private val key = stringPreferencesKey("stats")

    /** What a newer version or a bug might leave behind. */
    private val unreadable = """{"sent":"many"}"""

    private fun TestScope.started(store: MemoryStore) = StatsRepository(store, backgroundScope).also {
        it.start(MutableStateFlow(true))
        runCurrent()
    }

    private suspend fun stored(store: MemoryStore) = store.data.first()[key]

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
        runCurrent()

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
        runCurrent()

        assertEquals(42L, AppJson.decodeFromString<Stats>(stored(store)!!).sent)
    }

    @Test
    fun theFirstStartWritesNewStats() = runTest {
        val store = MemoryStore()
        started(store)
        assertTrue(AppJson.decodeFromString<Stats>(stored(store)!!).since > 0)
    }
}
