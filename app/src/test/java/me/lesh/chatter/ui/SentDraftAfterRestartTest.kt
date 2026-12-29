package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SendResult
import org.junit.Assert.assertEquals
import org.junit.Test

/** A message on its way when Android saves the window, delivered before the process ends. */
@OptIn(ExperimentalCoroutinesApi::class)
class SentDraftAfterRestartTest {
    private val scope = TestScope()
    private val result = CompletableDeferred<SendResult>()
    private val outbox = object : Outbox {
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) = result.await()
        override fun slowSeconds(channel: String) = 0
        override suspend fun report(result: SendResult) = Unit
    }
    private val delivered = mutableSetOf<String>()
    private val leaving = Composer(scope, outbox, onSavedDraftDelivered = { delivered += it }).apply {
        useAccount("me", setOf("me"))
        show("forsen", listOf("forsen"))
    }

    private fun type(text: String) {
        leaving.input = TextFieldValue(text, TextRange(text.length))
    }

    private fun sendFirst() {
        type("first")
        leaving.send()
        scope.runCurrent()
    }

    private fun ends(sending: SendResult = SendResult.Ok) {
        result.complete(sending)
        scope.runCurrent()
        scope.advanceTimeBy(60_000)
    }

    private fun openedAgain(saved: String) = Composer(scope, outbox).also { after ->
        after.restore(saved)
        scope.launch { after.dropDelivered { delivered } }
        scope.runCurrent()
        after.show("forsen", listOf("forsen"))
        after.useAccount("me", setOf("me"))
    }

    private val question = ChatItem(id = "q1", channel = "forsen", kind = MessageKind.Chat, timestamp = 0, login = "asker", displayName = "asker", text = "who is winning?")
    private val joke = question.copy(id = "j1", text = "knock knock")

    @Test
    fun whatWentOutIsNotBackInFrontOfTheTextTypedBehindIt() {
        sendFirst()
        "second".fold("first ") { text, letter -> (text + letter).also(::type) }
        val saved = leaving.save()!!
        ends()
        assertEquals("while the app lives", "second", leaving.input.text)
        val after = openedAgain(saved)
        assertEquals("after a restart", "second", after.input.text)
        assertEquals(TextRange(6), after.input.selection)
    }

    @Test
    fun theAnswerBegunMeanwhileStaysWithoutTheTextThatWentOut() {
        sendFirst()
        leaving.startReply(question)
        val saved = leaving.save()!!
        ends()
        assertEquals("while the app lives", "" to "q1", leaving.input.text to leaving.replyTo?.id)
        val after = openedAgain(saved)
        assertEquals("after a restart", "" to "q1", after.input.text to after.replyTo?.id)
    }

    @Test
    fun theTextTypedBehindAnAnswerThatWentOutAnswersNobody() {
        leaving.startReply(joke)
        sendFirst()
        type("first second")
        val saved = leaving.save()!!
        ends()
        assertEquals("while the app lives", "second" to null, leaving.input.text to leaving.replyTo?.id)
        val after = openedAgain(saved)
        assertEquals("after a restart", "second" to null, after.input.text to after.replyTo?.id)
    }

    @Test
    fun aSentTextChangedMeanwhileStaysWhole() {
        sendFirst()
        type("firs")
        type("fireworks")
        val saved = leaving.save()!!
        ends()
        assertEquals("fireworks", openedAgain(saved).input.text)
    }

    @Test
    fun nothingIsLostWhenTheMessageNeverWentOut() {
        leaving.startReply(joke)
        sendFirst()
        type("first second")
        val saved = leaving.save()!!
        val endedWhileWaiting = openedAgain(saved)
        ends(SendResult.NotConnected)
        val endedAfterFailing = openedAgain(saved)
        for (after in listOf(endedWhileWaiting, endedAfterFailing)) assertEquals("first second" to "j1", after.input.text to after.replyTo?.id)
    }

    @Test
    fun aDraftAnOlderVersionSavedWhileSendingIsStillRead() {
        val saved = """{"byAccount":{"me":{"forsen":{"text":"first","sendId":"s1"}}}}"""
        assertEquals("first", openedAgain(saved).input.text)
        delivered += "s1"
        assertEquals("", openedAgain(saved).input.text)
    }
}
