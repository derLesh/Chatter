package me.lesh.chatter.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The cache behind the images of 7TV paints, with a text's length standing in for an image's size. */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedLoadsTest {
    private val fetched = mutableListOf<String>()

    private fun TestScope.loads(maxBytes: Int = 10) = SharedLoads<String>(maxBytes, String::length, backgroundScope)

    private suspend fun SharedLoads<String>.load(key: String, value: String? = "1234") = get(key) {
        fetched += key
        value
    }

    @Test
    fun whatWasLoadedIsThereAtOnce() = runTest {
        val loads = loads()
        assertNull(loads.cached("a"))
        assertEquals("1234", loads.load("a"))
        assertEquals("1234", loads.cached("a"))
        assertEquals("1234", loads.load("a"))
        assertEquals(listOf("a"), fetched)
    }

    @Test
    fun theOneNotUsedForLongestGoesFirst() = runTest {
        val loads = loads()
        loads.load("a")
        loads.load("b")
        loads.cached("a")
        loads.load("c")
        assertNull(loads.cached("b"))
        assertEquals(listOf("1234", "1234"), listOf(loads.cached("a"), loads.cached("c")))
    }

    @Test
    fun oneTooLargeToKeepIsStillHandedOut() = runTest {
        val loads = loads(maxBytes = 3)
        assertEquals("1234", loads.load("a"))
        assertNull(loads.cached("a"))
    }

    @Test
    fun rowsWaitingForTheSameImageShareOneLoadEvenIfOneLeaves() = runTest {
        val loads = loads()
        val answer = CompletableDeferred<String>()
        val results = mutableListOf<String?>()
        val rows = List(3) {
            launch {
                results += loads.get("a") {
                    fetched += "a"
                    answer.await()
                }
            }
        }
        runCurrent()
        rows.first().cancel()
        answer.complete("1234")
        rows.forEach { it.join() }
        assertEquals(listOf("a"), fetched)
        assertEquals(listOf<String?>("1234", "1234"), results)
    }

    @Test
    fun aLoadThatFoundNothingIsTriedAgain() = runTest {
        val loads = loads()
        assertNull(loads.load("a", value = null))
        assertEquals("1234", loads.load("a"))
        assertEquals(listOf("a", "a"), fetched)
    }

    @Test
    fun clearingMakesRoomForAsMuchAsBefore() = runTest {
        val loads = loads()
        loads.load("a")
        loads.load("b")
        loads.clear()
        assertNull(loads.cached("a"))
        loads.load("c")
        loads.load("d")
        assertEquals(listOf("1234", "1234"), listOf(loads.cached("c"), loads.cached("d")))
    }
}
