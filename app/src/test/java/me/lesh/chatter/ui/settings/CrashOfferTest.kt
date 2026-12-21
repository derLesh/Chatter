package me.lesh.chatter.ui.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.crash.CrashLog
import me.lesh.chatter.crash.DeviceInfo
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The question after a start whether to report the last crash. */
@OptIn(ExperimentalCoroutinesApi::class)
class CrashOfferTest {
    @get:Rule val folder = TemporaryFolder()

    private val log by lazy { CrashLog(folder.root.resolve("crashes"), DeviceInfo("0.8.0", 8, "16", 36, "Google Pixel 9")) }
    private val exitsRead = CompletableDeferred<Unit>()

    private fun TestScope.offer() = CrashOffer(backgroundScope, log, exitsRead, StandardTestDispatcher(testScheduler))

    @Test
    fun asksAboutTheLastCrashOnceEarlierExitsAreRead() = runTest {
        log.write("main", IllegalStateException("broken"))
        val offer = offer()
        runCurrent()
        assertNull(offer.toOffer.value)

        exitsRead.complete(Unit)
        runCurrent()
        assertNotNull(offer.toOffer.value)
    }

    @Test
    fun asksOncePerCrash() = runTest {
        log.write("main", IllegalStateException("broken"))
        exitsRead.complete(Unit)
        val first = offer()
        runCurrent()
        first.offered()
        assertNull(first.toOffer.value)
        runCurrent()

        val next = offer()
        runCurrent()
        assertNull(next.toOffer.value)
    }
}
