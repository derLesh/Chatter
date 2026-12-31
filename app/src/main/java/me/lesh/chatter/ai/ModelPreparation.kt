package me.lesh.chatter.ai

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlin.time.Duration.Companion.seconds

/**
 * Finds out what the on-device model can do and fetches it if it is missing. One run at a time: the
 * settings start one on every visit, and a download can take hours.
 */
internal class ModelPreparation(
    private val state: MutableStateFlow<ModelState>,
    /** Whether the feature the model is for is still turned on. */
    private val wanted: () -> Boolean,
    private val check: suspend () -> ModelState,
    private val download: suspend () -> Unit,
) {
    private val running = Mutex()

    suspend fun run() {
        if (!running.tryLock()) return
        try {
            state.value = check()
            // One started before this process, which AICore tells it nothing about.
            while (state.value == ModelState.Downloading) {
                delay(CHECK_AGAIN_AFTER)
                if (!wanted()) return
                state.value = check()
            }
            if (state.value == ModelState.Downloadable) download()
        } finally {
            running.unlock()
        }
    }

    companion object {
        val CHECK_AGAIN_AFTER = 30.seconds
    }
}
