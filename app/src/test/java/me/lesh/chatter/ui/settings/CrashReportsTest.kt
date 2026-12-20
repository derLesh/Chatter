package me.lesh.chatter.ui.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.crash.CrashLog
import me.lesh.chatter.crash.DeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The crash page's list and the question after a start whether to report the last crash. */
@OptIn(ExperimentalCoroutinesApi::class)
class CrashReportsTest {
    @get:Rule val folder = TemporaryFolder()

    private val log by lazy { CrashLog(folder.root.resolve("crashes"), DeviceInfo("0.8.0", 8, "16", 36, "Google Pixel 9")) }
    private val exitsRead = CompletableDeferred<Unit>()

    private fun TestScope.reports() = CrashReports(backgroundScope, log, exitsRead, StandardTestDispatcher(testScheduler))

    @Test
    fun asksAboutTheLastCrashOnceEarlierExitsAreRead() = runTest {
        log.write("main", IllegalStateException("broken"))
        val reports = reports()
        runCurrent()
        assertNull(reports.toOffer.value)

        exitsRead.complete(Unit)
        runCurrent()
        assertNotNull(reports.toOffer.value)
    }

    @Test
    fun asksOncePerCrash() = runTest {
        log.write("main", IllegalStateException("broken"))
        exitsRead.complete(Unit)
        val first = reports()
        runCurrent()
        first.offered()
        assertNull(first.toOffer.value)
        runCurrent()

        val next = reports()
        runCurrent()
        assertNull(next.toOffer.value)
    }

    @Test
    fun listsDeletesAndClears() = runTest {
        log.write("main", IllegalStateException("first"), at = 1_000)
        log.write("main", IllegalStateException("second"), at = 2_000)
        val reports = reports()
        assertNull(reports.crashes.value)

        reports.load()
        runCurrent()
        assertEquals(listOf(2_000L, 1_000L), reports.crashes.value!!.map { it.at })

        reports.delete(2_000)
        runCurrent()
        assertEquals(listOf(1_000L), reports.crashes.value!!.map { it.at })

        reports.clear()
        runCurrent()
        assertEquals(emptyList<Long>(), reports.crashes.value!!.map { it.at })
        assertNull(reports.last())
    }
}
