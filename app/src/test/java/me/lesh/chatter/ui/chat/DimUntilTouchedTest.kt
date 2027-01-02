package me.lesh.chatter.ui.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DimUntilTouchedTest {
    private val touches = MutableSharedFlow<Unit>(extraBufferCapacity = 10)
    private val inUse = MutableStateFlow(false)

    private fun TestScope.dimmed(): List<Boolean> {
        val dimmed = mutableListOf<Boolean>()
        backgroundScope.launch { dimWhileUntouched(touches, inUse).collect { dimmed += it } }
        runCurrent()
        return dimmed
    }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun brightWhenOpenedAndDimmedAMinuteLater() = runTest {
        val dimmed = dimmed()
        pass(DIM_AFTER_TOUCH_MS - 1)
        assertEquals(listOf(false), dimmed)

        pass(1)
        assertEquals(listOf(false, true), dimmed)
    }

    @Test
    fun aTouchStartsTheMinuteAgain() = runTest {
        val dimmed = dimmed()
        pass(DIM_AFTER_TOUCH_MS - 1)
        touches.emit(Unit)
        pass(DIM_AFTER_TOUCH_MS - 1)
        assertEquals(listOf(false), dimmed)

        pass(1)
        assertEquals(listOf(false, true), dimmed)
    }

    @Test
    fun aTouchBrightensUntilTheNextQuietMinute() = runTest {
        val dimmed = dimmed()
        pass(DIM_AFTER_TOUCH_MS)
        touches.emit(Unit)
        runCurrent()
        assertEquals(listOf(false, true, false), dimmed)

        pass(DIM_AFTER_TOUCH_MS)
        assertEquals(listOf(false, true, false, true), dimmed)
    }

    @Test
    fun staysBrightWhileInUseHoweverLong() = runTest {
        inUse.value = true
        val dimmed = dimmed()
        pass(10 * DIM_AFTER_TOUCH_MS)
        assertEquals(listOf(false), dimmed)
    }

    @Test
    fun aTouchWhileInUseDoesNotStartTheMinute() = runTest {
        inUse.value = true
        val dimmed = dimmed()
        touches.emit(Unit)
        pass(10 * DIM_AFTER_TOUCH_MS)
        assertEquals(listOf(false), dimmed)
    }

    @Test
    fun beingUsedBrightensAndTheMinuteStartsAfterIt() = runTest {
        val dimmed = dimmed()
        pass(DIM_AFTER_TOUCH_MS)
        inUse.value = true
        runCurrent()
        assertEquals(listOf(false, true, false), dimmed)

        pass(10 * DIM_AFTER_TOUCH_MS)
        inUse.value = false
        pass(DIM_AFTER_TOUCH_MS - 1)
        assertEquals(listOf(false, true, false), dimmed)

        pass(1)
        assertEquals(listOf(false, true, false, true), dimmed)
    }
}
