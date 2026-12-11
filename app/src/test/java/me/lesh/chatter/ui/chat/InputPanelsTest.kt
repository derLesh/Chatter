package me.lesh.chatter.ui.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InputPanelsTest {
    private val panels = InputPanels(TestScope(UnconfinedTestDispatcher()))

    /** A list of recently sent messages that arrives when the test says so. */
    private class Loading {
        val result = CompletableDeferred<List<String>>()
        val load: suspend () -> List<String> = { result.await() }
    }

    @Test
    fun theRecentlySentPanelOpensOnceItsListIsThere() {
        panels.toggle()
        val loading = Loading()
        panels.openRecentFromMenu(loading.load)
        assertEquals(InputPanel.Menu, panels.open)

        loading.result.complete(listOf("gg", "hi"))
        assertEquals(InputPanel.RecentlySent, panels.open)
        assertEquals(listOf("gg", "hi"), panels.recent)
    }

    @Test
    fun aListArrivingAfterTheMenuClosedOpensNothing() {
        panels.toggle()
        val loading = Loading()
        panels.openRecentFromMenu(loading.load)
        panels.close()

        loading.result.complete(listOf("gg"))
        assertNull(panels.open)
        assertEquals(emptyList<String>(), panels.recent)
    }

    @Test
    fun aListForAnEarlierOpeningIsDroppedWhenTheMenuIsOpenAgain() {
        panels.toggle()
        val late = Loading()
        panels.openRecentFromMenu(late.load)
        panels.toggle()
        panels.toggle()

        late.result.complete(listOf("old"))
        assertEquals(InputPanel.Menu, panels.open)
        assertEquals(emptyList<String>(), panels.recent)

        val current = Loading()
        panels.openRecentFromMenu(current.load)
        current.result.complete(listOf("new"))
        assertEquals(InputPanel.RecentlySent, panels.open)
        assertEquals(listOf("new"), panels.recent)
    }

    @Test
    fun theMenuEntriesDoNothingOnceTheMenuIsClosing() {
        var picked = 0
        panels.fromMenu { picked++ }
        panels.openFromMenu(InputPanel.Saved)
        panels.openRecentFromMenu { listOf("gg") }
        assertNull(panels.open)
        assertEquals(0, picked)

        panels.toggle()
        panels.fromMenu { picked++ }
        assertEquals(1, picked)
        assertNull(panels.open)
    }

    @Test
    fun aPanelPickedFromTheMenuTakesItsPlaceAndTheDotsCloseIt() {
        panels.toggle()
        panels.openFromMenu(InputPanel.ChatModes)
        assertEquals(InputPanel.ChatModes, panels.open)
        assertFalse(panels.menuOpen)

        panels.toggle()
        assertNull(panels.open)
        panels.toggle()
        assertTrue(panels.menuOpen)
    }

    @Test
    fun onlyThePanelsNamedAreClosed() {
        panels.toggle()
        panels.openFromMenu(InputPanel.Scheduled)
        panels.closeIfOpen(InputPanel.RecentlySent, InputPanel.Saved, InputPanel.ChatModes)
        assertEquals(InputPanel.Scheduled, panels.open)

        panels.closeIfOpen(InputPanel.Scheduled)
        assertNull(panels.open)
    }
}
