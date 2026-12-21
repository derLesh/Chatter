package me.lesh.chatter.ui.settings

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.crash.CrashLog
import me.lesh.chatter.crash.DeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The list on the crash page. */
@OptIn(ExperimentalCoroutinesApi::class)
class CrashesViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val log by lazy { CrashLog(folder.root.resolve("crashes"), DeviceInfo("0.8.0", 8, "16", 36, "Google Pixel 9")) }

    private fun TestScope.viewModel() = CrashesViewModel(log, backgroundScope, StandardTestDispatcher(testScheduler))

    @Test
    fun listsDeletesAndClears() = runTest {
        log.write("main", IllegalStateException("first"), at = 1_000)
        log.write("main", IllegalStateException("second"), at = 2_000)
        val vm = viewModel()
        assertNull(vm.crashes.value)

        vm.load()
        runCurrent()
        assertEquals(listOf(2_000L, 1_000L), vm.crashes.value!!.map { it.at })

        vm.delete(2_000)
        runCurrent()
        assertEquals(listOf(1_000L), vm.crashes.value!!.map { it.at })

        vm.clear()
        runCurrent()
        assertEquals(emptyList<Long>(), vm.crashes.value!!.map { it.at })
        assertNull(vm.last())
    }

    @Test
    fun clearsEvenIfTheUserLeavesRightAway() = runTest {
        log.write("main", IllegalStateException("broken"))
        val vm = viewModel()
        val store = ViewModelStore().apply { put("crashes", vm) }

        vm.clear()
        store.clear()
        runCurrent()

        assertNull(log.latest())
    }
}
