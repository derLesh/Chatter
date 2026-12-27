package me.lesh.chatter.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

private const val MB = 1024L * 1024

class PictureMemoryTest {
    // 256 MB for one picture, and 64 for one animation.
    private val memory = PictureMemory(phoneMemory = 8_192 * MB)

    private fun still(megabytes: Long) = PictureNeeds(megabytes * MB)
    private fun gif(megabytes: Long) = PictureNeeds(megabytes * MB, animated = true, playing = megabytes * MB)

    /** Null when there is no room for it. */
    private suspend fun play(animation: Any): Any? = try {
        memory.decode(gif(64), animation = { it }) { animation }
    } catch (_: PictureNeedsTooMuchException) {
        null
    }

    @Test
    fun aPictureMayTakeWhatThePhoneHasRoomFor() {
        memory.check(still(256))
        assertThrows(PictureNeedsTooMuchException::class.java) { memory.check(still(257)) }
        memory.check(gif(64))
        assertThrows(PictureNeedsTooMuchException::class.java) { memory.check(gif(65)) }

        val smallPhone = PictureMemory(phoneMemory = 1_900 * MB)
        smallPhone.check(still(128))
        assertThrows(PictureNeedsTooMuchException::class.java) { smallPhone.check(still(129)) }
    }

    @Test
    fun largePicturesAreDecodedOneAfterAnother() = runTest {
        val first = CompletableDeferred<Unit>()
        val decoded = mutableListOf<Int>()
        val waiting = launch {
            memory.decode(still(200), animation = { null }) { first.await(); decoded += 1 }
        }
        launch { memory.decode(still(200), animation = { null }) { decoded += 2 } }
        runCurrent()
        assertEquals(emptyList<Int>(), decoded)

        // Scrolled away, or broken: the next one gets its turn.
        waiting.cancel()
        runCurrent()
        assertEquals(listOf(2), decoded)
    }

    @Test
    fun animationsShareTheirMemory() = runTest {
        val shown = List(4) { Any() }
        shown.forEach { assertNotNull(play(it)) }
        assertNull(play(Any()))
        assertEquals(4, shown.size)
    }

    @Test
    fun animationsScrolledAwayMakeRoom() = runTest {
        repeat(20) { assertNotNull(play(Any())) }
    }

    @Test
    fun aFailedAnimationTakesNoRoom() = runTest {
        repeat(5) {
            try {
                memory.decode<Any>(gif(64), animation = { picture -> picture }) { throw IOException("broken") }
            } catch (_: IOException) {
                // As expected.
            }
        }
        assertNotNull(play(Any()))
    }
}
