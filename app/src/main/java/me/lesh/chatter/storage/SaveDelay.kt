package me.lesh.chatter.storage

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest

/**
 * Lets changes pile up before they are written: [onScreenMs] while the app is on screen, and
 * [inBackgroundMs] otherwise, where every write wakes the disk. Coming to the screen or leaving it
 * starts over with the other time, so whoever waits here has to save on leaving by other means.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun waitToSave(inFront: StateFlow<Boolean>, onScreenMs: Long, inBackgroundMs: Long) {
    inFront.mapLatest { onScreen -> delay(if (onScreen) onScreenMs else inBackgroundMs) }.first()
}
