package me.lesh.chatter.ai

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModelPreparationTest {
    private var onPhone = ModelState.Downloading
    private var checks = 0
    private var downloads = 0
    private var wanted = true
    private val state = MutableStateFlow(ModelState.Unknown)
    private val preparation = ModelPreparation(
        state,
        wanted = { wanted },
        check = {
            checks++
            onPhone
        },
        download = {
            downloads++
            state.value = ModelState.Ready
        },
    )

    @Test
    fun severalVisitsDuringADownloadCheckOnItOnce() = runTest {
        repeat(3) { backgroundScope.launch { preparation.run() } }
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(ModelPreparation.CHECK_AGAIN_AFTER)
        runCurrent()
        assertEquals(2, checks)
    }

    @Test
    fun turningTheFeatureOffEndsTheChecks() = runTest {
        backgroundScope.launch { preparation.run() }
        runCurrent()
        wanted = false
        onPhone = ModelState.Downloadable
        advanceTimeBy(ModelPreparation.CHECK_AGAIN_AFTER * 3)
        assertEquals(1, checks)
        assertEquals("not fetched for a feature that is off", 0, downloads)

        wanted = true
        preparation.run()
        assertEquals("turned on again", 1, downloads)
        assertEquals(ModelState.Ready, state.value)
    }

    @Test
    fun aDownloadThatFinishesIsNoticed() = runTest {
        backgroundScope.launch { preparation.run() }
        runCurrent()
        onPhone = ModelState.Ready
        advanceTimeBy(ModelPreparation.CHECK_AGAIN_AFTER)
        runCurrent()
        assertEquals(ModelState.Ready, state.value)
        assertEquals(0, downloads)
    }
}
