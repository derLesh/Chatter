package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/** Opens [channels] and watches them while [body] runs, which gets what each of them shows. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun MessageBuffers.watched(
    dispatcher: TestDispatcher,
    vararg channels: String,
    body: (shown: (channel: String) -> List<ChatItem>) -> Unit,
) = runTest(dispatcher) {
    channels.forEach(::open)
    val watchers = channels.map { launch { messages(it).collect {} } }
    body { channel ->
        advanceUntilIdle()
        messages(channel).value
    }
    watchers.forEach { it.cancel() }
}
