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
import java.time.LocalDateTime
import java.time.ZoneId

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
        stats.countSent("forsen", emptyList(), emptyList(), at = System.currentTimeMillis())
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
        stats.countSent("forsen", emptyList(), emptyList(), at = System.currentTimeMillis())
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
        stats.countSent("forsen", emptyList(), emptyList(), at = System.currentTimeMillis())
        stats.saveNow()
        runCurrent()

        assertEquals(42L, AppJson.decodeFromString<Stats>(stored(store)!!).sent)
    }

    @Test
    fun whatIsCountedInTheOpenAppIsSavedSoonAlsoAfterACountInTheBackground() = runTest {
        val store = MemoryStore(preferencesOf(key to AppJson.encodeToString(Stats(since = 1))))
        suspend fun saved() = AppJson.decodeFromString<Stats>(stored(store)!!)
        val inFront = MutableStateFlow(false)
        val stats = StatsRepository(store, backgroundScope)
        stats.start(inFront)
        runCurrent()
        stats.countReceived("forsen")
        testScheduler.advanceTimeBy(60_000L)

        inFront.value = true
        runCurrent()
        stats.countMention(null)
        testScheduler.advanceTimeBy(31_000L)
        assertEquals(1L, saved().mentions)

        // A short look at the app brings no early write for what comes after it.
        inFront.value = false
        runCurrent()
        inFront.value = true
        runCurrent()
        stats.countReceived("forsen")
        inFront.value = false
        runCurrent()
        stats.countReceived("forsen")
        testScheduler.advanceTimeBy(9 * 60_000L)
        assertEquals("in the background it can wait", 2L, saved().received)
        testScheduler.advanceTimeBy(2 * 60_000L)
        assertEquals(3L, saved().received)
    }

    @Test
    fun whatIsCountedBeforeTheStoredStatsAreReadIsAdded() = runTest {
        val store = MemoryStore(preferencesOf(key to AppJson.encodeToString(Stats(sent = 41, received = 5, since = 1))))
        val stats = StatsRepository(store, backgroundScope)
        stats.start(MutableStateFlow(true))
        stats.countSent("forsen", emptyList(), emptyList(), at = System.currentTimeMillis())
        stats.countReceived("forsen")
        stats.live().first()
        stats.countMention(null)
        runCurrent()
        stats.saveNow()
        runCurrent()

        val saved = AppJson.decodeFromString<Stats>(stored(store)!!)
        assertEquals(Triple(42L, 6L, 1L), Triple(saved.sent, saved.received, saved.mentions))
    }

    @Test
    fun aMessageCountsForTheDayItCameOn() = runTest {
        fun at(text: String) = LocalDateTime.parse(text).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        var now = at("2026-12-31T23:59")
        val stats = StatsRepository(MemoryStore(preferencesOf(key to AppJson.encodeToString(Stats(since = 1)))), backgroundScope) { now }
        stats.start(MutableStateFlow(false))
        runCurrent()
        repeat(2) { stats.countReceived("forsen") }
        now = at("2027-01-01T00:01")
        stats.countReceived("forsen")

        val counted = stats.live().first()
        assertEquals(listOf(2L, 1L), listOf(2026, 2027).map { counted.year(it).received })
        assertEquals(mapOf("2026-12-31" to mapOf("forsen" to 2L), "2027-01-01" to mapOf("forsen" to 1L)), counted.backgroundReceived)

        stats.countSent("forsen", emptyList(), emptyList(), at = at("2026-12-31T23:59"))
        assertEquals(setOf("2026-12-31"), stats.live().first().activeDays)
        assertEquals(listOf(1L, 0L), listOf(2026, 2027).map { stats.live().first().year(it).sent })
    }

    @Test
    fun theFirstStartWritesNewStats() = runTest {
        val store = MemoryStore()
        started(store)
        assertTrue(AppJson.decodeFromString<Stats>(stored(store)!!).since > 0)
    }
}
