package me.lesh.chatter.ui.bubble

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.ui.Composer
import me.lesh.chatter.ui.Outbox
import me.lesh.chatter.ui.chat.PlannedTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What was written in a bubble that closes because its channel is opened in the app. */
@OptIn(ExperimentalCoroutinesApi::class)
class BubbleDraftsTest {
    private val scope = TestScope()
    private val bubbleScope = CoroutineScope(scope.coroutineContext + Job())
    private var answer = CompletableDeferred(SendResult.Ok)
    private val outbox = object : Outbox {
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) = answer.await()
        override fun slowSeconds(channel: String) = 0
        override suspend fun report(result: SendResult) = Unit
    }
    private val accounts = setOf("me", "alt")
    private val app = Composer(scope, outbox).apply { useAccount("me", accounts) }
    private val bubble = Composer(bubbleScope, outbox).apply {
        useAccount("me", accounts)
        show("forsen", listOf("forsen"))
    }
    private val drafts = BubbleDrafts().apply { opened(bubble) }

    private val question = ChatItem(id = "q", channel = "forsen", kind = MessageKind.Chat, timestamp = 0, login = "asker", text = "who won?")

    private fun Composer.type(text: String) {
        input = TextFieldValue(text, TextRange(text.length))
    }

    private fun appTakes() = drafts.take { app.takeOver(it.account, app.pageShowing(it.channel), it.draft) }

    private fun closeBubble() {
        drafts.closed(bubble, forGood = true)
        bubbleScope.cancel()
        appTakes()
    }

    @Test
    fun theAppGoesOnWithTheWholeDraft() {
        bubble.startReply(question)
        bubble.type("nobody")
        bubble.plannedTime = PlannedTime.In(10)
        app.show("forsen", listOf("forsen"))
        closeBubble()

        assertEquals(TextFieldValue("nobody", TextRange(6)), app.input)
        assertEquals("q", app.replyTo?.id)
        assertEquals(PlannedTime.In(10), app.plannedTime)
        assertTrue(drafts.left.value.isEmpty())
    }

    @Test
    fun onAnotherPageItWaitsAsTheChannelsDraft() {
        bubble.type("nobody")
        app.show("xqc", listOf("xqc"))
        app.type("hi xqc")
        closeBubble()

        assertEquals("hi xqc", app.input.text)
        assertEquals(setOf("forsen"), app.draftPages)
        app.show("forsen", listOf("forsen"))
        assertEquals("nobody", app.input.text)
    }

    @Test
    fun aCombinedChatWritesInTheBubblesChannel() {
        bubble.type("nobody")
        app.show("+both", listOf("xqc", "forsen"))
        closeBubble()

        assertEquals("nobody", app.input.text)
        assertEquals("forsen", app.sendChannel)
    }

    @Test
    fun aTextAlreadyInTheAppStaysAndTheOtherWaits() {
        bubble.type("from the bubble")
        app.show("forsen", listOf("forsen"))
        app.type("from the app")
        assertTrue("the bubble may not close", drafts.writersIn("forsen").none { app.hasRoom(it, "forsen") })

        closeBubble()
        assertEquals("from the app", app.input.text)

        app.type("")
        appTakes()
        assertEquals("from the bubble", app.input.text)
    }

    @Test
    fun itWaitsForTheAccountItWasWrittenAs() {
        bubble.type("as me")
        app.show("forsen", listOf("forsen"))
        app.useAccount("alt", accounts)
        bubble.useAccount("alt", accounts)
        closeBubble()
        assertEquals("", app.input.text)

        app.useAccount("me", accounts)
        assertEquals("as me", app.input.text)
    }

    @Test
    fun itWaitsUntilTheAppKnowsItsAccounts() {
        bubble.type("nobody")
        closeBubble()
        val started = Composer(scope, outbox)
        val fresh = BubbleDrafts().apply {
            opened(bubble)
            closed(bubble, forGood = true)
        }
        fresh.take { started.takeOver(it.account, "forsen", it.draft) }
        assertEquals("not lost before the login is read", 1, fresh.left.value.size)
    }

    @Test
    fun theDraftOfARemovedAccountIsDropped() {
        bubble.type("as me")
        app.useAccount("alt", setOf("alt"))
        closeBubble()
        assertTrue(drafts.left.value.isEmpty())
        app.useAccount("me", accounts)
        app.show("forsen", listOf("forsen"))
        assertEquals("", app.input.text)
    }

    @Test
    fun aSentOrClearedTextDoesNotComeBack() {
        bubble.type("sent")
        bubble.send()
        scope.runCurrent()
        assertTrue(drafts.writersIn("forsen").isEmpty())
        bubble.type("cleared")
        bubble.type("")
        app.show("forsen", listOf("forsen"))
        closeBubble()
        assertEquals("", app.input.text)
        assertNull(app.replyTo)
    }

    @Test
    fun aMessageStillWaitingForTheConnectionIsNotLost() {
        answer = CompletableDeferred()
        bubble.type("waiting")
        bubble.send()
        scope.runCurrent()
        app.show("forsen", listOf("forsen"))
        closeBubble()
        assertEquals("waiting", app.input.text)
    }

    @Test
    fun aBubbleAndroidOpensAgainKeepsItsText() {
        bubble.type("nobody")
        drafts.closed(bubble, forGood = false)
        assertTrue(drafts.left.value.isEmpty())
        assertTrue(drafts.writersIn("forsen").isEmpty())
    }
}
