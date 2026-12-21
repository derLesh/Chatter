package me.lesh.chatter.testing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.ExternalResource

/** Stands in for the main thread, where a view model's own coroutines run; `runTest` shares its clock. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcher : ExternalResource() {
    override fun before() = Dispatchers.setMain(StandardTestDispatcher())
    override fun after() = Dispatchers.resetMain()
}
