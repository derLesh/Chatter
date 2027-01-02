package me.lesh.chatter.testing

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent

/** Moves the clock on and runs what is due by then, the last moment included. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.pass(millis: Long) {
    advanceTimeBy(millis)
    runCurrent()
}
