package me.lesh.chatter.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A whisper shows from the tap on, goes out in the order written, and stays with Twitch's reason when refused. */
@OptIn(ExperimentalCoroutinesApi::class)
class WhisperOutboxTest {
    private val answers = ArrayDeque<CompletableDeferred<WhisperResult>>()
    private val delivered = mutableListOf<OutgoingWhisper>()

    private fun outbox(scope: CoroutineScope) = WhisperOutbox(scope) { whisper ->
        delivered += whisper
        CompletableDeferred<WhisperResult>().also(answers::addLast).await()
    }

    private fun answer(sent: Boolean, message: String = "") = answers.removeFirst().complete(WhisperResult(sent, message))

    @Test
    fun aWhisperShowsWhileItIsSentAndLeavesOnceTwitchTookIt() = runTest {
        val outbox = outbox(backgroundScope)
        outbox.send("me", "Mila", "7", "hi")
        runCurrent()
        val shown = outbox.whispers.value.single()
        assertTrue(shown.sending)
        assertEquals("mila", shown.login)

        answer(sent = true)
        runCurrent()
        assertEquals(emptyList<OutgoingWhisper>(), outbox.whispers.value)
    }

    @Test
    fun whispersGoOutOneAtATimeInTheOrderWritten() = runTest {
        val outbox = outbox(backgroundScope)
        outbox.send("me", "mila", "7", "first")
        outbox.send("me", "mila", "7", "second")
        runCurrent()
        assertEquals(listOf("first"), delivered.map { it.text })

        answer(sent = true)
        runCurrent()
        assertEquals(listOf("first", "second"), delivered.map { it.text })
    }

    @Test
    fun aRefusedWhisperKeepsItsReasonAndGoesAgainUnderItsIdAndTime() = runTest {
        val outbox = outbox(backgroundScope)
        outbox.send("me", "mila", "7", "hi")
        runCurrent()
        outbox.delete(outbox.whispers.value.single().id)
        assertEquals("one still being sent stays", 1, outbox.whispers.value.size)

        answer(sent = false, message = "Twitch refused the whisper")
        runCurrent()
        val refused = outbox.whispers.value.single()
        assertEquals("Twitch refused the whisper", refused.refusal)

        outbox.retry(refused.id)
        runCurrent()
        assertTrue(outbox.whispers.value.single().sending)
        assertEquals(delivered[0].id to delivered[0].timestamp, delivered[1].id to delivered[1].timestamp)

        answer(sent = false, message = "again")
        runCurrent()
        outbox.delete(refused.id)
        assertEquals(emptyList<OutgoingWhisper>(), outbox.whispers.value)
    }

    @Test
    fun aRemovedAccountTakesTheWhisperBeingSentAlong() = runTest {
        val outbox = outbox(backgroundScope)
        outbox.send("me", "mila", "7", "hi")
        runCurrent()
        outbox.forget(listOf("me"))
        answer(sent = false, message = "refused")
        runCurrent()
        assertEquals(emptyList<OutgoingWhisper>(), outbox.whispers.value)
    }
}
