package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Refusal
import me.lesh.chatter.chat.ReplyInfo
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.chat.PlannedTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the user writes as they move between pages, answer messages and send: the flows of the
 * chat screen, without a phone, a login or live messages.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComposerFlowTest {
    /** A few messages in two channels, and the pages that show them. */
    private object Fixture {
        const val FORSEN = "forsen"
        const val XQC = "xqc"
        const val BOTH = "#both"
        val bothChannels = listOf(FORSEN, XQC)

        val question = message("q1", XQC, "asker", "who is winning?")
        val joke = message("j1", FORSEN, "joker", "knock knock")
        /** An answer in a conversation that [question] started. */
        val answer = message("a1", XQC, "helper", "@asker nobody", ReplyInfo("q1", "asker", "Asker", "who is winning?"))

        private fun message(id: String, channel: String, login: String, text: String, reply: ReplyInfo? = null) = ChatItem(
            id = id,
            channel = channel,
            kind = MessageKind.Chat,
            timestamp = 0,
            login = login,
            displayName = login,
            text = text,
            reply = reply,
        )
    }

    /** Hands each message to the test, which decides when and how sending ends. */
    private class ControlledOutbox : Outbox {
        class Sending(val channel: String, val text: String, val replyTo: ChatItem?, val sendId: String, val account: String?) {
            val result = CompletableDeferred<SendResult>()
        }

        val sending = ArrayDeque<Sending>()
        val reported = mutableListOf<SendResult>()
        var slowSeconds = 0

        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult =
            Sending(channel, text, replyTo, sendId, account).also(sending::addLast).result.await()

        override fun slowSeconds(channel: String) = slowSeconds

        override suspend fun report(result: SendResult) {
            reported += result
        }
    }

    private val scope = TestScope()
    private val outbox = ControlledOutbox()
    private val words = WordSuggestions(MutableStateFlow(Settings()), { emptyList() }, { emptyList() }, { emptyList() }, {})
    private val composer = Composer(scope, outbox).apply { useAccount("me", setOf("me")) }

    private fun showChannel(channel: String) = composer.show(channel, listOf(channel))
    private fun showBoth() = composer.show(Fixture.BOTH, Fixture.bothChannels)

    private fun type(text: String) {
        composer.input = TextFieldValue(text, TextRange(text.length))
    }

    /** Puts [emote] in at the cursor, as the emote picker does. */
    private fun pick(emote: String) {
        composer.input = words.insert(composer.input, emote)
    }

    /** Sends and returns what reached the chat; the send has not finished yet. */
    private fun send(): ControlledOutbox.Sending {
        composer.send()
        scope.runCurrent()
        return outbox.sending.removeFirst()
    }

    private fun pauseTyping() = scope.advanceUntilIdle()

    private fun ControlledOutbox.Sending.finish(result: SendResult = SendResult.Ok) {
        this.result.complete(result)
        scope.runCurrent()
    }

    @Test
    fun eachPageKeepsItsOwnDraft() {
        showChannel(Fixture.FORSEN)
        type("for forsen")
        showBoth()
        type("for both")
        showChannel(Fixture.XQC)

        assertEquals("", composer.input.text)
        assertEquals(setOf(Fixture.FORSEN, Fixture.BOTH), composer.draftPages)
        showChannel(Fixture.FORSEN)
        assertEquals("for forsen", composer.input.text)
        showBoth()
        assertEquals("for both", composer.input.text)
    }

    @Test
    fun aTuckedHintStaysWithItsDraft() {
        showBoth()
        type("!remind ")
        composer.tuckedHint = "!remind"
        composer.selectSendChannel(Fixture.XQC)
        assertEquals("!remind", composer.tuckedHint)

        showChannel(Fixture.FORSEN)
        assertNull(composer.tuckedHint)
        type("!remind ")
        showBoth()
        assertEquals("!remind", composer.tuckedHint)
    }

    @Test
    fun aCombinedChatKeepsTheChannelItWritesTo() {
        showBoth()
        assertEquals(Fixture.FORSEN, composer.sendChannel)
        composer.selectSendChannel(Fixture.XQC)
        type("hi xqc")
        showChannel(Fixture.FORSEN)
        assertEquals(Fixture.FORSEN, composer.sendChannel)

        showBoth()
        assertEquals(Fixture.XQC, composer.sendChannel)
        val sent = send()
        assertEquals(Fixture.XQC to "hi xqc", sent.channel to sent.text)
    }

    @Test
    fun aReplyGoesToTheChannelOfTheAnsweredMessage() {
        showBoth()
        composer.startReply(Fixture.question)
        assertEquals(Fixture.XQC, composer.sendChannel)
        type("forsen is")
        val sent = send()
        assertEquals(Fixture.XQC, sent.channel)
        assertEquals("q1", sent.replyTo?.id)
    }

    @Test
    fun choosingAnotherChannelDropsTheReply() {
        showBoth()
        composer.startReply(Fixture.question)
        type("still here")
        composer.selectSendChannel(Fixture.FORSEN)
        assertNull(composer.replyTo)
        assertEquals("still here", composer.input.text)
    }

    /** The picture screen sent the answer while the chat stood on another page. */
    @Test
    fun aReplySentWithAPictureIsDroppedOnAnyPageAndTheTextStays() {
        showBoth()
        composer.startReply(Fixture.question)
        type("still here")
        showChannel(Fixture.FORSEN)
        composer.startReply(Fixture.joke)
        composer.dropReply(Fixture.question)
        assertEquals("j1", composer.replyTo?.id)

        composer.dropReply(Fixture.joke)
        assertNull(composer.replyTo)
        showBoth()
        assertNull(composer.replyTo)
        assertEquals("still here", composer.input.text)
    }

    @Test
    fun aReplyComesBackWithItsPage() {
        showBoth()
        composer.startReply(Fixture.question)
        type("forsen is")
        showChannel(Fixture.FORSEN)
        assertNull(composer.replyTo)

        showBoth()
        assertEquals("q1", composer.replyTo?.id)
        assertEquals(Fixture.XQC, composer.sendChannel)
        assertEquals(1, composer.replyStarts)
    }

    @Test
    fun aReplyLeavesWithTheChannelOfItsMessage() {
        showBoth()
        composer.startReply(Fixture.question)
        composer.show(Fixture.BOTH, listOf(Fixture.FORSEN))
        assertNull(composer.replyTo)
        assertEquals(Fixture.FORSEN, composer.sendChannel)
    }

    /** A user card or conversation can still be open for a moment after its channel left the screen. */
    @Test
    fun aMessageOfAChannelNotOnScreenCannotBeAnswered() {
        showChannel(Fixture.FORSEN)
        composer.startReply(Fixture.joke)
        type("who is there?")
        composer.startReply(Fixture.answer)

        val sent = send()
        assertEquals(Fixture.FORSEN, sent.channel)
        assertEquals(Fixture.joke, sent.replyTo)
        assertEquals("who is there?", sent.text)
    }

    @Test
    fun anAnswerTypedInAConversationWaitsWithItsPageWhenAnotherChatIsAskedFor() {
        showChannel(Fixture.XQC)
        openConversation(Fixture.answer)
        type("me too")
        composer.leaveConversation()
        showChannel(Fixture.FORSEN)
        assertEquals("", composer.input.text)
        assertNull(composer.replyTo)

        showChannel(Fixture.XQC)
        val sent = send()
        assertEquals("me too", sent.text)
        assertEquals(Fixture.answer, sent.replyTo)
    }

    @Test
    fun aConversationOnlyReadLeavesNoDraft() {
        showChannel(Fixture.XQC)
        openConversation(Fixture.answer)
        composer.leaveConversation()
        showChannel(Fixture.FORSEN)
        assertEquals(emptySet<String>(), composer.draftPages)
    }

    @Test
    fun aRefusedAnswerWaitsForAChannelOnceItsOwnLeftTheCombinedChat() {
        showBoth()
        composer.startReply(Fixture.question)
        type("me")
        val sending = send()
        sending.finish()
        composer.show(Fixture.BOTH, listOf(Fixture.FORSEN, "other"))
        composer.onRefused(Refusal(Fixture.XQC, sending.sendId))

        assertEquals("me", composer.input.text)
        assertNull(composer.sendChannel)
        composer.selectSendChannel(Fixture.FORSEN)
        assertNull(composer.replyTo)
        assertEquals("me", composer.input.text)
    }

    private fun showBothWithoutXqc() = composer.show(Fixture.BOTH, listOf(Fixture.FORSEN, "other"))

    /** Taps Send, which must not do anything yet. */
    private fun assertNothingGoesOut() {
        composer.send()
        scope.runCurrent()
        assertEquals(emptyList<String>(), outbox.sending.map { "${it.channel}: ${it.text}" })
    }

    @Test
    fun aTextWaitsForAChannelOnceItsOwnLeftTheCombinedChat() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("only meant for xqc")
        showBothWithoutXqc()
        assertNothingGoesOut()
        assertEquals("only meant for xqc", composer.input.text)
        assertEquals(Fixture.XQC, composer.lostChannel)

        composer.selectSendChannel("other")
        assertNull(composer.lostChannel)
        assertEquals("other", send().channel)
    }

    @Test
    fun aTextWaitsForAPickWithOnlyOneChannelLeftToo() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("only meant for xqc")
        composer.show(Fixture.BOTH, listOf(Fixture.FORSEN))
        assertNothingGoesOut()

        composer.selectSendChannel(Fixture.FORSEN)
        assertEquals(Fixture.FORSEN, send().channel)
    }

    @Test
    fun anAnswerIsWholeAgainOnceItsChannelIsBackInTheCombinedChat() {
        showBoth()
        composer.startReply(Fixture.question)
        type("you are")
        showBothWithoutXqc()
        assertNothingGoesOut()

        showBoth()
        val sent = send()
        assertEquals(Fixture.XQC, sent.channel)
        assertEquals("q1", sent.replyTo?.id)
    }

    @Test
    fun aDraftOnAnotherTabWaitsForAChannelToo() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("only meant for xqc")
        showChannel(Fixture.FORSEN)
        showBothWithoutXqc()
        assertEquals("only meant for xqc", composer.input.text)
        assertNothingGoesOut()

        showChannel(Fixture.FORSEN)
        assertEquals(Fixture.FORSEN, composer.sendChannel)
        showBoth()
        assertEquals(Fixture.XQC, composer.sendChannel)
    }

    @Test
    fun aMessageForLaterWaitsForAChannelToo() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        composer.plannedTime = PlannedTime.In(5)
        showBothWithoutXqc()
        assertNull(composer.sendChannel)
        assertEquals(PlannedTime.In(5), composer.plannedTime)
    }

    @Test
    fun withoutATextACombinedChatGoesOnWithItsFirstChannel() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        showBothWithoutXqc()
        assertEquals(Fixture.FORSEN, composer.sendChannel)
    }

    @Test
    fun aTextThatWentOutAfterItsChannelLeftHoldsNothingBack() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("just in time")
        val sending = send()
        showBothWithoutXqc()
        assertNull(composer.sendChannel)
        sending.finish()
        assertEquals("", composer.input.text)
        assertEquals(Fixture.FORSEN, composer.sendChannel)
    }

    @Test
    fun aTextWaitingForAChannelKeepsNoOtherAccountFromWriting() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("only meant for xqc")
        showBothWithoutXqc()
        switchTo("second")
        assertEquals(Fixture.FORSEN, composer.sendChannel)

        switchTo("me")
        assertEquals("only meant for xqc", composer.input.text)
        assertNothingGoesOut()
    }

    @Test
    fun aConversationAnswersInPlaceAndClosingItLeavesTheDraft() {
        // The conversation's input is the page's input.
        showBoth()
        composer.selectSendChannel(Fixture.FORSEN)
        openConversation(Fixture.answer)
        type("thanks")
        send().finish()
        assertNull(composer.replyTo)

        composer.startReply(Fixture.answer)
        type("one more")
        composer.closeConversation()
        assertEquals("one more", composer.input.text)
        assertNull(composer.replyTo)
        assertEquals(Fixture.XQC, composer.sendChannel)
    }

    /** As the chat does when a reply line is tapped. */
    private fun openConversation(item: ChatItem) {
        composer.openConversation()
        composer.startReply(item)
    }

    @Test
    fun aHalfWrittenAnswerGoesOnAfterLookingAtAnotherConversation() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        type("forsen is")
        openConversation(Fixture.answer)
        composer.closeConversation()

        val sent = send()
        assertEquals("forsen is", sent.text)
        assertEquals("q1", sent.replyTo?.id)
        assertEquals("the keyboard stays closed", 2, composer.replyStarts)
    }

    @Test
    fun anAnswerWithNothingTypedYetGoesOnAfterAConversation() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        openConversation(Fixture.answer)
        composer.closeConversation()
        assertEquals("q1", composer.replyTo?.id)
    }

    @Test
    fun anAnswerGoesOnAfterItsOwnConversation() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.answer)
        type("me too")
        openConversation(Fixture.answer)
        composer.closeConversation()
        assertEquals("a1", composer.replyTo?.id)
    }

    @Test
    fun anAnswerInACombinedChatKeepsItsChannelAfterAConversationInAnother() {
        showBoth()
        composer.startReply(Fixture.joke)
        type("who is there?")
        openConversation(Fixture.answer)
        assertEquals(Fixture.XQC, composer.sendChannel)
        composer.closeConversation()

        val sent = send()
        assertEquals(Fixture.FORSEN, sent.channel)
        assertEquals("j1", sent.replyTo?.id)
    }

    @Test
    fun aHalfWrittenMessageKeepsItsChannelAfterAConversationInAnother() {
        showBoth()
        composer.selectSendChannel(Fixture.FORSEN)
        type("hello forsen")
        openConversation(Fixture.answer)
        composer.closeConversation()

        val sent = send()
        assertEquals(Fixture.FORSEN, sent.channel)
        assertNull(sent.replyTo)
    }

    @Test
    fun anAnswerIsNotBroughtBackOnceItsChannelLeftTheCombinedChat() {
        showBoth()
        composer.startReply(Fixture.joke)
        type("who is there?")
        openConversation(Fixture.answer)
        composer.show(Fixture.BOTH, listOf(Fixture.XQC, "other"))
        composer.closeConversation()
        assertEquals(Fixture.FORSEN, composer.lostChannel)
        assertNothingGoesOut()
    }

    @Test
    fun aTextWithoutAChannelStillWaitsForOneAfterAConversation() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("hi xqc")
        showBothWithoutXqc()
        openConversation(Fixture.joke)
        composer.closeConversation()
        assertEquals("hi xqc", composer.input.text)
        assertEquals(Fixture.XQC, composer.lostChannel)
        assertNothingGoesOut()
    }

    @Test
    fun anAnswerGoesOnAfterWritingInAnotherConversation() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        openConversation(Fixture.answer)
        type("thanks")
        send().finish()
        composer.closeConversation()
        assertEquals("q1", composer.replyTo?.id)
        assertEquals("", composer.input.text)
    }

    @Test
    fun anAnswerBegunRightAfterSendingGoesOnAfterAConversation() {
        showChannel(Fixture.XQC)
        type("hello")
        val sending = send()
        type("hello forsen is")
        composer.startReply(Fixture.question)
        sending.finish()
        openConversation(Fixture.answer)
        pauseTyping()
        composer.closeConversation()
        assertEquals("forsen is", composer.input.text)
        assertEquals("q1", composer.replyTo?.id)
    }

    @Test
    fun anAnswerSentFromAConversationIsNotStartedAgain() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.answer)
        openConversation(Fixture.answer)
        type("thanks")
        send().finish()
        composer.startReply(Fixture.answer)
        composer.closeConversation()
        assertNull(composer.replyTo)
    }

    @Test
    fun aPictureSentAsTheAnswerFromAConversationIsNotAnsweredAgain() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.answer)
        openConversation(Fixture.answer)
        composer.dropReply(Fixture.answer)
        composer.closeConversation()
        assertNull(composer.replyTo)
    }

    /** It was written for the conversation, so it must not go to whoever was being answered before. */
    @Test
    fun textWrittenInAConversationAnswersNobodyOnceItCloses() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        openConversation(Fixture.answer)
        type("thanks")
        composer.closeConversation()
        assertEquals("thanks", composer.input.text)
        assertNull(composer.replyTo)
    }

    @Test
    fun textStillOnItsWayFromAConversationIsNotPutBehindTheOldAnswer() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        type("nobody")
        openConversation(Fixture.answer)
        val sending = send()
        composer.closeConversation()
        sending.finish(SendResult.NotConnected)
        assertEquals("nobody", composer.input.text)
        assertNull(composer.replyTo)
    }

    @Test
    fun anAnswerWaitsWithItsPageWhenThePageChangesUnderAConversation() {
        showBoth()
        composer.startReply(Fixture.joke)
        type("who is there?")
        openConversation(Fixture.answer)
        showChannel(Fixture.XQC)
        composer.closeConversation()
        assertNull(composer.replyTo)
        assertEquals("", composer.input.text)

        showBoth()
        assertEquals("who is there?", composer.input.text)
        assertEquals("j1", composer.replyTo?.id)
        assertEquals(Fixture.FORSEN, composer.sendChannel)
    }

    @Test
    fun anAnswerWaitsWithItsAccountWhenItChangesUnderAConversation() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        type("nobody")
        openConversation(Fixture.answer)
        composer.useAccount("other", setOf("me", "other"))
        composer.closeConversation()
        assertNull(composer.replyTo)

        composer.useAccount("me", setOf("me", "other"))
        assertEquals("nobody", composer.input.text)
        assertEquals("q1", composer.replyTo?.id)
    }

    @Test
    fun theNextAccountsAnswerGoesOnAfterAConversationTheOtherOneOpened() {
        showBoth()
        switchTo("second")
        composer.startReply(Fixture.joke)
        type("who is there?")
        switchTo("me")
        openConversation(Fixture.answer)
        switchTo("second")
        assertEquals("the conversation answers its own message", "a1", composer.replyTo?.id)

        composer.closeConversation()
        assertEquals("who is there?", composer.input.text)
        assertEquals("j1", composer.replyTo?.id)
        assertEquals(Fixture.FORSEN, composer.sendChannel)
    }

    @Test
    fun anAnswerSurvivesTheProcessEndingUnderAConversation() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        type("nobody")
        openConversation(Fixture.answer)
        val saved = composer.save()!!

        val after = Composer(scope, outbox)
        after.restore(saved)
        after.show(Fixture.XQC, listOf(Fixture.XQC))
        after.useAccount("me", setOf("me"))
        assertEquals("nobody", after.input.text)
        assertEquals("q1", after.replyTo?.id)
    }

    /** Turning the phone takes the conversation away without closing it. */
    @Test
    fun aConversationThatVanishesGivesTheOldAnswerBack() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        type("nobody")
        openConversation(Fixture.answer)
        composer.leaveConversation()
        assertEquals("q1", composer.replyTo?.id)

        // Leaving once more, as a screen that starts without one does, changes nothing.
        type("")
        composer.startReply(Fixture.answer)
        composer.leaveConversation()
        assertEquals("a1", composer.replyTo?.id)
    }

    @Test
    fun textWrittenInAConversationThatVanishesKeepsItsMessage() {
        showChannel(Fixture.XQC)
        composer.startReply(Fixture.question)
        openConversation(Fixture.answer)
        type("thanks")
        composer.leaveConversation()
        assertEquals("a1", composer.replyTo?.id)
        assertEquals("thanks", composer.input.text)
    }

    @Test
    fun aSendThatEndsOnAnotherPageLeavesThatPageAlone() {
        showChannel(Fixture.FORSEN)
        type("first")
        val sending = send()
        showChannel(Fixture.XQC)
        type("second, not sent")

        sending.finish()
        assertEquals("second, not sent", composer.input.text)
        assertEquals(emptySet<String>(), composer.draftPages)
        showChannel(Fixture.FORSEN)
        assertEquals("", composer.input.text)
    }

    @Test
    fun aSendThatEndsAfterTypingOnKeepsOnlyTheNewText() {
        showChannel(Fixture.FORSEN)
        type("first")
        val sending = send()
        type("first ")
        type("first s")
        type("first second")
        sending.finish()
        pauseTyping()
        assertEquals("second", composer.input.text)
        assertEquals(TextRange(6), composer.input.selection)
    }

    @Test
    fun quickSendsFromThePickerNeverRepeatWhatWentOut() {
        showChannel(Fixture.FORSEN)
        pick("Kappa")
        val first = send()
        pick("Kappa")
        first.finish()
        val second = send()
        pick("LUL")
        pick("Kappa")
        second.finish()
        assertEquals(listOf("Kappa", "Kappa", "LUL Kappa"), listOf(first.text, second.text, send().text))
    }

    @Test
    fun aPickedEmoteStaysPickedOnceTheMessageBeforeItWentOut() {
        showChannel(Fixture.FORSEN)
        pick("Kappa")
        val sending = send()
        pick("LUL")
        sending.finish()
        pauseTyping()
        assertTrue(composer.input.isPicked(0, 3))
    }

    /** Written so fast that it stands right behind the message still on its way. */
    @Test
    fun aMessageBegunWithoutASpaceIsKeptWithoutTheOneBeforeIt() {
        showChannel(Fixture.FORSEN)
        type("gg")
        val sending = send()
        "wp".fold("gg") { text, letter -> (text + letter).also(::type) }
        sending.finish()
        pauseTyping()
        assertEquals("wp", composer.input.text)
    }

    @Test
    fun anEmojiTypedRightBehindTheSentTextIsKeptAlone() {
        showChannel(Fixture.FORSEN)
        type("lol")
        val sending = send()
        type("lol😂")
        sending.finish()
        pauseTyping()
        assertEquals("😂", composer.input.text)
    }

    @Test
    fun aWordWrittenAnewWhileSendingStaysWhole() {
        showChannel(Fixture.FORSEN)
        type("lol")
        val sending = send()
        type("l")
        type("lo")
        type("lollipop")
        sending.finish()
        pauseTyping()
        assertEquals("lollipop", composer.input.text)
    }

    @Test
    fun aTextThatReplacesTheSentOneStaysWhole() {
        showChannel(Fixture.FORSEN)
        type("hello")
        val sending = send()
        composer.input = composer.input.copy(selection = TextRange(0, 5))
        type("hello there")
        sending.finish()
        pauseTyping()
        assertEquals("hello there", composer.input.text)
    }

    /** A suggestion, in the app or on the keyboard, replaces the word that just went out. */
    @Test
    fun aSentWordCompletedToAnotherStaysWhole() {
        showChannel(Fixture.FORSEN)
        type("lul")
        val sending = send()
        type("lulW ")
        sending.finish()
        pauseTyping()
        assertEquals("lulW ", composer.input.text)
    }

    @Test
    fun aSentTextCorrectedWhileSendingStaysWhole() {
        showChannel(Fixture.FORSEN)
        type("helo you")
        val sending = send()
        composer.input = TextFieldValue("hello you", TextRange(4))
        sending.finish()
        pauseTyping()
        assertEquals("hello you", composer.input.text)
    }

    /** Taking text out under the fingers loses letters: the keyboard starts anew. */
    @Test
    fun theSentTextLeavesTheInputOnlyOnceTypingPauses() {
        showChannel(Fixture.FORSEN)
        type("gg")
        val sending = send()
        type("gg w")
        sending.finish()
        for (text in listOf("gg we", "gg wel", "gg well")) {
            scope.advanceTimeBy(300)
            type(text)
            scope.runCurrent()
            assertEquals(text, composer.input.text)
        }
        pauseTyping()
        assertEquals("well", composer.input.text)
    }

    @Test
    fun whatWentOutIsNeitherKeptNorSavedWithTheDraftWhileStillTyping() {
        showChannel(Fixture.FORSEN)
        type("first")
        val sending = send()
        type("first second")
        sending.finish()
        val after = Composer(scope, outbox)
        after.restore(composer.save()!!)
        after.show(Fixture.FORSEN, listOf(Fixture.FORSEN))
        after.useAccount("me", setOf("me"))
        assertEquals("second", after.input.text)

        showChannel(Fixture.XQC)
        type("for xqc")
        pauseTyping()
        assertEquals("for xqc", composer.input.text)
        showChannel(Fixture.FORSEN)
        assertEquals("second", composer.input.text)
    }

    @Test
    fun aFailedSendKeepsWhatWasTypedOnBehindIt() {
        showChannel(Fixture.FORSEN)
        pick("Kappa")
        val sending = send()
        pick("LUL")
        sending.finish(SendResult.NotConnected)
        assertEquals("Kappa LUL ", composer.input.text)

        val again = send()
        assertEquals("Kappa LUL", again.text)
        again.finish()
        assertEquals("", composer.input.text)
    }

    @Test
    fun onlyTheNewTextIsLeftOnAPageLeftWhileSending() {
        showChannel(Fixture.FORSEN)
        type("first")
        val sending = send()
        type("first second")
        showChannel(Fixture.XQC)
        sending.finish()
        showChannel(Fixture.FORSEN)
        assertEquals("second", composer.input.text)
    }

    @Test
    fun onlyTheNewTextIsLeftAfterLeavingAndComingBackWhileSending() {
        showChannel(Fixture.FORSEN)
        type("first")
        val sending = send()
        showChannel(Fixture.XQC)
        showChannel(Fixture.FORSEN)
        type("first second")
        switchTo("second")
        switchTo("me")
        sending.finish()
        pauseTyping()
        assertEquals("second", composer.input.text)
    }

    @Test
    fun aFailedSendKeepsTheInputAndSaysWhy() {
        showChannel(Fixture.FORSEN)
        type("hello")
        send().finish(SendResult.NotConnected)
        assertEquals("hello", composer.input.text)
        assertEquals(listOf(SendResult.NotConnected), outbox.reported)
    }

    @Test
    fun aSecondTapWhileSendingSendsNothing() {
        showChannel(Fixture.FORSEN)
        type("once")
        val sending = send()
        composer.send()
        scope.runCurrent()
        assertEquals(0, outbox.sending.size)
        sending.finish()
    }

    /** The send button shows a message waiting, e.g. for the connection, on its own page only. */
    @Test
    fun aMessageOnItsWayShowsOnItsPageOnly() {
        showChannel(Fixture.FORSEN)
        type("hello")
        val sending = send()
        assertTrue(composer.sendingShown)
        showChannel(Fixture.XQC)
        assertFalse(composer.sendingShown)
        showChannel(Fixture.FORSEN)
        sending.finish()
        assertFalse(composer.sendingShown)
    }

    @Test
    fun theDraftsComeBackAfterTheProcessEnds() {
        showBoth()
        composer.startReply(Fixture.question)
        type("forsen is")
        showChannel(Fixture.FORSEN)
        type("hello")
        val saved = composer.save()!!

        val after = Composer(scope, outbox)
        after.restore(saved)
        after.show(Fixture.FORSEN, listOf(Fixture.FORSEN))
        after.useAccount("me", setOf("me"))
        assertEquals("hello", after.input.text)
        after.show(Fixture.BOTH, Fixture.bothChannels)
        assertEquals("forsen is", after.input.text)
        assertEquals("q1", after.replyTo?.id)
        assertEquals(Fixture.XQC, after.sendChannel)
    }

    @Test
    fun aPlannedTimeStaysWithItsPage() {
        showChannel(Fixture.FORSEN)
        composer.plannedTime = PlannedTime.In(5)
        type("later in forsen")
        showChannel(Fixture.XQC)
        assertNull(composer.plannedTime)

        showChannel(Fixture.FORSEN)
        assertEquals(PlannedTime.In(5), composer.plannedTime)
    }

    @Test
    fun aPlannedTimeComesBackAfterTheProcessEnds() {
        showChannel(Fixture.FORSEN)
        composer.plannedTime = PlannedTime.At(1_800_000_000_000)
        type("at a time")
        showChannel(Fixture.XQC)
        composer.plannedTime = PlannedTime.In(10)
        type("in ten")
        val saved = composer.save()!!

        val after = Composer(scope, outbox)
        after.restore(saved)
        after.show(Fixture.XQC, listOf(Fixture.XQC))
        after.useAccount("me", setOf("me"))
        assertEquals(PlannedTime.In(10), after.plannedTime)
        after.show(Fixture.FORSEN, listOf(Fixture.FORSEN))
        assertEquals(PlannedTime.At(1_800_000_000_000), after.plannedTime)
    }

    @Test
    fun aTimePickedBeforeTypingWaitsWithItsPage() {
        showChannel(Fixture.FORSEN)
        composer.plannedTime = PlannedTime.In(5)
        showChannel(Fixture.XQC)
        showChannel(Fixture.FORSEN)
        assertEquals(PlannedTime.In(5), composer.plannedTime)
    }

    @Test
    fun aMessageWrittenForLaterIsNeverSentAtOnce() {
        showChannel(Fixture.FORSEN)
        composer.plannedTime = PlannedTime.In(5)
        type("later")
        composer.send()
        scope.runCurrent()
        assertEquals(0, outbox.sending.size)
        assertEquals("later", composer.input.text)
    }

    private val accounts = setOf("me", "second")

    private fun switchTo(account: String) = composer.useAccount(account, accounts)

    @Test
    fun aDraftKeepsItsChannelWhileAnotherAccountWritesElsewhere() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("for xqc")
        switchTo("second")
        composer.selectSendChannel(Fixture.FORSEN)

        switchTo("me")
        assertEquals(Fixture.XQC, composer.sendChannel)
        val sending = send()
        assertEquals(Fixture.XQC, sending.channel)
        assertEquals("for xqc", sending.text)
    }

    @Test
    fun aDraftKeepsItsChannelAfterTheProcessEnds() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("for xqc")
        switchTo("second")
        composer.selectSendChannel(Fixture.FORSEN)
        val saved = composer.save()!!

        val after = Composer(scope, outbox)
        after.restore(saved)
        after.show(Fixture.BOTH, Fixture.bothChannels)
        after.useAccount("me", accounts)
        assertEquals("for xqc", after.input.text)
        assertEquals(Fixture.XQC, after.sendChannel)
    }

    @Test
    fun aDraftOnAnotherTabKeepsItsChannelThroughAnAccountSwitchAndTheProcessEnding() {
        showBoth()
        composer.selectSendChannel(Fixture.XQC)
        type("for xqc")
        showChannel(Fixture.FORSEN)
        switchTo("second")
        showBoth()
        composer.selectSendChannel(Fixture.FORSEN)
        showChannel(Fixture.FORSEN)
        val saved = composer.save()!!

        val after = Composer(scope, outbox)
        after.restore(saved)
        after.useAccount("me", accounts)
        after.show(Fixture.FORSEN, listOf(Fixture.FORSEN))
        after.show(Fixture.BOTH, Fixture.bothChannels)
        assertEquals("for xqc", after.input.text)
        assertEquals(Fixture.XQC, after.sendChannel)
    }

    @Test
    fun aMessageGoesOutAsTheAccountItWasWrittenAs() {
        showChannel(Fixture.FORSEN)
        type("as me")
        composer.send()
        switchTo("second")
        scope.runCurrent()
        assertEquals("me", outbox.sending.removeFirst().account)
    }

    @Test
    fun aRefusalAfterSwitchingAccountsWaitsForItsOwnAccount() {
        showChannel(Fixture.FORSEN)
        type("as me only")
        val sending = send()
        sending.finish()
        switchTo("second")

        composer.onRefused(Refusal(Fixture.FORSEN, sending.sendId))
        assertEquals("", composer.input.text)
        switchTo("me")
        assertEquals("as me only", composer.input.text)
    }

    @Test
    fun aRefusedMessageDoesNotFillAnAnswerBegunSince() {
        showChannel(Fixture.FORSEN)
        type("hello")
        val sending = send()
        sending.finish()
        composer.startReply(Fixture.joke)
        composer.onRefused(Refusal(Fixture.FORSEN, sending.sendId))
        assertEquals("", composer.input.text)
        assertEquals(Fixture.joke, composer.replyTo)
    }

    @Test
    fun aMessageRefusedDuringAConversationIsBackOnceItCloses() {
        showBoth()
        composer.selectSendChannel(Fixture.FORSEN)
        type("hello")
        val sending = send()
        sending.finish()
        openConversation(Fixture.answer)
        composer.onRefused(Refusal(Fixture.FORSEN, sending.sendId))
        assertEquals("the conversation answers someone else", "", composer.input.text)

        composer.closeConversation()
        assertEquals("hello", composer.input.text)
        assertEquals(Fixture.FORSEN, composer.sendChannel)
        assertNull(composer.replyTo)
    }

    @Test
    fun aMessageRefusedDuringAConversationIsBackAfterAnsweringThere() {
        showChannel(Fixture.XQC)
        type("hello")
        val sending = send()
        sending.finish()
        openConversation(Fixture.answer)
        composer.onRefused(Refusal(Fixture.XQC, sending.sendId))
        type("thanks")
        send().finish()
        composer.closeConversation()
        assertEquals("hello", composer.input.text)
    }

    @Test
    fun aRefusalIsNotLostToTheNextAccountWritingInTheSameChannel() {
        showChannel(Fixture.FORSEN)
        type("as me")
        val mine = send()
        mine.finish()
        switchTo("second")
        type("as second")
        val theirs = send()
        theirs.finish()

        composer.onRefused(Refusal(Fixture.FORSEN, mine.sendId))
        assertEquals("", composer.input.text)
        composer.onRefused(Refusal(Fixture.FORSEN, theirs.sendId))
        assertEquals("as second", composer.input.text)
        switchTo("me")
        assertEquals("as me", composer.input.text)
    }

    @Test
    fun aRefusalOfAnotherAccountLeavesItsNewDraftAlone() {
        showChannel(Fixture.FORSEN)
        type("first")
        val sending = send()
        sending.finish()
        type("written since")
        switchTo("second")

        composer.onRefused(Refusal(Fixture.FORSEN, sending.sendId))
        switchTo("me")
        assertEquals("written since", composer.input.text)
    }

    @Test
    fun aSendThatEndsAfterSwitchingAccountsClearsOnlyItsOwnDraft() {
        showChannel(Fixture.FORSEN)
        type("delivered")
        val sending = send()
        switchTo("second")
        // The same words written as the other account are a message of their own.
        type("delivered")

        sending.finish()
        assertEquals("delivered", composer.input.text)
        switchTo("me")
        assertEquals("", composer.input.text)
        assertEquals(emptySet<String>(), composer.draftPages)
    }

    @Test
    fun aSendThatEndsAfterSwitchingAccountsKeepsOnlyWhatWasWrittenSince() {
        showChannel(Fixture.FORSEN)
        type("delivered")
        val sending = send()
        type("delivered and more")
        switchTo("second")

        sending.finish()
        switchTo("me")
        assertEquals("and more", composer.input.text)
    }

    @Test
    fun anotherAccountMayWriteOnAPageWhileOneSendsThere() {
        showChannel(Fixture.FORSEN)
        type("as me")
        send()
        switchTo("second")
        type("as second")
        assertEquals("second", send().account)
    }

    @Test
    fun aDraftIsUnsentOnEveryPageAndAccountUntilItWentOut() {
        showChannel(Fixture.FORSEN)
        assertFalse(composer.hasUnsent)
        type("later")
        assertTrue("in the input", composer.hasUnsent)
        showChannel(Fixture.XQC)
        assertTrue("on another page", composer.hasUnsent)
        switchTo("second")
        assertTrue("of another account", composer.hasUnsent)

        switchTo("me")
        showChannel(Fixture.FORSEN)
        val sending = send()
        assertTrue("on its way", composer.hasUnsent)
        sending.finish()
        assertFalse(composer.hasUnsent)
    }

    @Test
    fun slowModeHoldsBackOnlyTheAccountThatWrote() {
        outbox.slowSeconds = 30
        showChannel(Fixture.FORSEN)
        type("slow")
        send().finish()
        assertNotNull(composer.sendWait)

        switchTo("second")
        assertNull(composer.sendWait)
        switchTo("me")
        assertNotNull(composer.sendWait)
    }

    @Test
    fun theChatHearsWhichMessageOfItsPageGoesOutButOfNoCommand() {
        val gone = mutableListOf<Pair<String, String>>()
        val writing = Composer(scope, outbox, onSending = { page, sendId -> gone += page to sendId }).apply { useAccount("me", setOf("me")) }
        fun send(text: String): ControlledOutbox.Sending {
            writing.input = TextFieldValue(text)
            writing.send()
            scope.runCurrent()
            return outbox.sending.removeFirst()
        }
        writing.show(Fixture.BOTH, Fixture.bothChannels)
        writing.startReply(Fixture.question)
        val answer = send("nobody")
        assertEquals("told before the chat can show it", listOf(Fixture.BOTH to answer.sendId), gone)
        answer.finish()
        send("/timeout asker 10").finish()
        assertEquals(1, gone.size)
        val action = send("/me waves").apply { finish() }
        assertEquals(Fixture.BOTH to action.sendId, gone.last())
    }

    /** What Android saved when the window was left, and what [composer] reported until the process ended. */
    private val delivered = mutableSetOf<String>()
    private val leaving = Composer(scope, outbox, onSavedDraftDelivered = { delivered += it }).apply { useAccount("me", setOf("me", "second")) }

    /** Sends [text] and leaves the window at once. */
    private fun sendAndLeave(text: String): Pair<ControlledOutbox.Sending, String> {
        leaving.show(Fixture.FORSEN, listOf(Fixture.FORSEN))
        leaving.input = TextFieldValue(text)
        leaving.send()
        scope.runCurrent()
        return outbox.sending.removeFirst() to leaving.save()!!
    }

    private fun openedAgain(saved: String): Composer {
        val after = Composer(scope, outbox)
        after.restore(saved)
        scope.launch { after.dropDelivered { delivered } }
        scope.runCurrent()
        after.show(Fixture.FORSEN, listOf(Fixture.FORSEN))
        after.useAccount("me", setOf("me", "second"))
        return after
    }

    @Test
    fun aMessageThatWentOutAfterLeavingIsNoDraftOnceTheProcessEnded() {
        val (sending, saved) = sendAndLeave("on my way")
        sending.finish()
        scope.advanceTimeBy(60_000)
        assertEquals("", openedAgain(saved).input.text)
    }

    @Test
    fun aMessageThatNeverWentOutIsADraftAgain() {
        val (sending, saved) = sendAndLeave("on my way")
        assertEquals("on my way", openedAgain(saved).input.text)
        sending.finish(SendResult.NotConnected)
        scope.advanceTimeBy(60_000)
        assertEquals("on my way", openedAgain(saved).input.text)
    }

    @Test
    fun aMessageRefusedAfterLeavingIsADraftAgain() {
        val (sending, saved) = sendAndLeave("on my way")
        sending.finish()
        scope.advanceTimeBy(8_000)
        assertEquals("on my way", openedAgain(saved).input.text)
        leaving.onRefused(Refusal(Fixture.FORSEN, sending.sendId))
        scope.advanceTimeBy(60_000)
        assertEquals("on my way", openedAgain(saved).input.text)
    }

    @Test
    fun onlyWhatWasWrittenOnAfterSendingComesBack() {
        val (sending, _) = sendAndLeave("first")
        leaving.input = TextFieldValue("first and more", TextRange(14))
        val saved = leaving.save()!!
        sending.finish()
        scope.advanceTimeBy(60_000)
        assertEquals("and more", openedAgain(saved).input.text)
    }

    @Test
    fun onlyTheDraftThatWentOutIsDropped() {
        leaving.show(Fixture.XQC, listOf(Fixture.XQC))
        leaving.input = TextFieldValue("for later")
        leaving.useAccount("second", setOf("me", "second"))
        leaving.show(Fixture.FORSEN, listOf(Fixture.FORSEN))
        leaving.input = TextFieldValue("as second")
        leaving.useAccount("me", setOf("me", "second"))
        val (sending, saved) = sendAndLeave("on my way")
        sending.finish()
        scope.advanceTimeBy(60_000)
        val after = openedAgain(saved)
        assertEquals("", after.input.text)
        assertEquals(setOf(Fixture.XQC), after.draftPages)
        after.useAccount("second", setOf("me", "second"))
        assertEquals("as second", after.input.text)
    }

    /** A composer whose field deletes as a keyboard does, and how much it deleted each time. */
    private fun composerWithKeyboard(deleted: MutableList<Int>): Composer {
        lateinit var typing: Composer
        typing = Composer(scope, outbox, deleteStart = { text, length ->
            deleted += length
            typing.input = TextFieldValue(text.text.drop(length), TextRange(text.selection.start - length))
        })
        typing.useAccount("me", setOf("me"))
        typing.show(Fixture.FORSEN, listOf(Fixture.FORSEN))
        return typing
    }

    @Test
    fun aSentTextIsDeletedThroughTheKeyboard() {
        val deleted = mutableListOf<Int>()
        val typing = composerWithKeyboard(deleted)
        typing.input = TextFieldValue("hello", TextRange(5))
        typing.send()
        scope.runCurrent()
        outbox.sending.removeFirst().finish()
        assertEquals("", typing.input.text)
        assertEquals(listOf(5), deleted)
    }

    @Test
    fun onlyTheSentTextIsDeletedOnceTypingPauses() {
        val deleted = mutableListOf<Int>()
        val typing = composerWithKeyboard(deleted)
        typing.input = TextFieldValue("hello", TextRange(5))
        typing.send()
        scope.runCurrent()
        typing.input = TextFieldValue("hello ", TextRange(6))
        typing.input = TextFieldValue("hello y", TextRange(7))
        outbox.sending.removeFirst().finish()
        assertEquals("hello y", typing.input.text)
        pauseTyping()
        assertEquals(TextFieldValue("y", TextRange(1)), typing.input)
        assertEquals(listOf(6), deleted)
    }
}
