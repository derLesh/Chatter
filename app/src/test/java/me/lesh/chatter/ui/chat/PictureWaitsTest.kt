package me.lesh.chatter.ui.chat

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import coil3.network.HttpException
import coil3.network.NetworkResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.PictureTooLargeException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** When a picture that failed to load is asked for again. */
@OptIn(ExperimentalCoroutinesApi::class)
class PictureWaitsTest {
    private val network = MutableStateFlow<Any?>("Wi-Fi")
    private val sameEmoteLoaded = MutableSharedFlow<Unit>()
    private val lifecycle = LifecycleRegistry.createUnsafe(
        object : LifecycleOwner {
            override val lifecycle: Lifecycle get() = error("Only its registry is used")
        },
    ).apply { currentState = Lifecycle.State.RESUMED }

    private val askedAt = mutableListOf<Long>()
    private var error: Throwable? = UnknownHostException()

    private fun TestScope.show() = backgroundScope.launch {
        PictureWaits(network).untilLoaded(lifecycle, sameEmoteLoaded) {
            askedAt += currentTime / 1_000
            error?.let { throw it }
        }
    }

    private fun TestScope.advanceSeconds(seconds: Int) {
        advanceTimeBy(seconds * 1_000L)
        runCurrent()
    }

    @Test
    fun whileOnlyTheHostIsDownTheWaitsGrowToAMinute() = runTest {
        show()
        advanceSeconds(200)
        assertEquals(listOf(0L, 5, 15, 35, 75, 135, 195), askedAt)
    }

    @Test
    fun oneThatHasLoadedIsNotAskedForAgain() = runTest {
        val row = show()
        advanceSeconds(1)
        error = null
        advanceSeconds(600)
        assertEquals(listOf(0L, 5), askedAt)
        assertTrue(row.isCompleted)
    }

    @Test
    fun aChangedNetworkEndsALongWaitAndStartsOver() = runTest {
        show()
        advanceSeconds(80)
        askedAt.clear()
        network.value = "mobile"
        advanceSeconds(10)
        assertEquals(listOf(81L, 86), askedAt)
    }

    @Test
    fun theSameEmoteInANewMessageEndsTheWait() = runTest {
        show()
        advanceSeconds(80)
        askedAt.clear()
        sameEmoteLoaded.emit(Unit)
        advanceSeconds(1)
        assertEquals(listOf(80L), askedAt)
    }

    @Test
    fun aPictureThatIsGoneIsAskedForOnce() = runTest {
        for (gone in listOf(http(404), http(403), http(410), PictureTooLargeException(1, "https://example.com".toHttpUrl()), IllegalStateException("Not a picture"))) {
            askedAt.clear()
            error = gone
            val row = show()
            advanceSeconds(600)
            network.value = gone
            advanceSeconds(600)
            assertEquals("$gone", 1, askedAt.size)
            assertTrue(row.isCompleted)
        }
    }

    @Test
    fun nothingIsAskedForInTheBackground() = runTest {
        show()
        runCurrent()
        lifecycle.currentState = Lifecycle.State.CREATED
        network.value = "mobile"
        advanceSeconds(3_600)
        assertEquals(1, askedAt.size)
        lifecycle.currentState = Lifecycle.State.STARTED
        runCurrent()
        assertEquals(2, askedAt.size)
    }

    @Test
    fun aRowScrolledAwayAsksNoMore() = runTest {
        val row = show()
        advanceSeconds(1)
        row.cancel()
        network.value = "mobile"
        advanceSeconds(600)
        assertEquals(1, askedAt.size)
    }

    @Test
    fun aHostThatIsBusyOrNotReachedMayAnswerLater() {
        for (passing in listOf(http(429), http(500), http(503), http(504), UnknownHostException(), SocketTimeoutException())) {
            assertTrue("$passing", PictureWaits.mayPass(passing))
        }
        assertFalse(PictureWaits.mayPass(OutOfMemoryError()))
    }

    private fun http(status: Int) = HttpException(NetworkResponse(code = status))
}
