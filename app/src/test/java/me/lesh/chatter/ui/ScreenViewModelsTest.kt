package me.lesh.chatter.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.LocalRetainedValuesStoreProvider
import androidx.compose.runtime.retain.ManagedRetainedValuesStore
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** How long a screen's view model lives: past turning the phone, not past leaving the screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreenViewModelsTest {
    private class Page : ViewModel() {
        var cleared = false
            private set

        override fun onCleared() {
            cleared = true
        }
    }

    /** What Compose keeps for the activity while Android recreates it, until the activity ends. */
    private val kept = ManagedRetainedValuesStore()
    private var open by mutableStateOf(true)
    private val shown = mutableListOf<Page>()

    @Test
    fun staysTheSameWhileTheScreenIsOpen() = runTest {
        val window = window()
        repeat(2) { frame() }
        assertEquals(1, shown.distinct().size)
        window.dispose()
    }

    @Test
    fun outlivesTurningThePhone() = runTest {
        window().dispose()
        val after = window()

        assertSame(shown.first(), shown.last())
        assertEquals(false, shown.first().cleared)
        after.dispose()
    }

    @Test
    fun isClearedWithTheScreenAndMadeAnewForTheNext() = runTest {
        val window = window()
        open = false
        frame()
        assertEquals(true, shown.single().cleared)

        open = true
        frame()
        assertNotSame(shown.first(), shown.last())
        window.dispose()
    }

    @Test
    fun isClearedWhenTheWindowCloses() = runTest {
        window().dispose()
        kept.dispose()
        assertEquals(true, shown.single().cleared)
    }

    private val clock = BroadcastFrameClock()

    private fun TestScope.window(): Composition {
        val recomposer = Recomposer(backgroundScope.coroutineContext + clock)
        backgroundScope.launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        return Composition(NoNodes(), recomposer).apply {
            setContent {
                LocalRetainedValuesStoreProvider(kept) {
                    if (open) ScreenViewModels { shown += viewModel { Page() } }
                }
            }
            runCurrent()
        }
    }

    private fun TestScope.frame() {
        Snapshot.sendApplyNotifications()
        runCurrent()
        clock.sendFrame(0)
        runCurrent()
    }

    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }
}
