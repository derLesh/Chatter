package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Refusal
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** The picture screen has closed when Twitch refuses its message, so the text comes back into the chat's input. */
@OptIn(ExperimentalCoroutinesApi::class)
class RefusedPictureTest {
    private val scope = TestScope()
    private var clock = 1_000L
    private var slowSeconds = 0
    private var lastSendId = ""
    /** By send id, the page whose chat was told of the pictures. */
    private val shownBy = HashMap<String, String>()

    private val composer = Composer(
        scope,
        object : Outbox {
            override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) = SendResult.Ok
            override fun slowSeconds(channel: String) = slowSeconds
            override suspend fun report(result: SendResult) = Unit
        },
        onSending = { page, sendId -> shownBy[sendId] = page },
        now = { clock++ },
    ).apply { useAccount("me", setOf("me", "second")) }

    private val sender = PictureSender(
        scope,
        object : PictureOutbox {
            override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = UploadedPicture(LINK, null)
            override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) = Unit
            override val account = "me"
            override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult {
                lastSendId = sendId
                return SendResult.Ok
            }
            override suspend fun report(result: SendResult) = Unit
            override fun discard(picture: Picture) = Unit
        },
        onSent = composer::sentPictures,
    )

    private val question = ChatItem(id = "q1", channel = XQC, kind = MessageKind.Chat, timestamp = 0, login = "asker", text = "who is winning?")

    private fun showChannel(channel: String) = composer.show(channel, listOf(channel))
    private fun showBoth() = composer.show(BOTH, listOf(FORSEN, XQC))

    private fun sendPicture(caption: String, channel: String = XQC, replyTo: ChatItem? = null) {
        sender.open(listOf(Picture(File("shared.png"), "image/png")), channel, UploadTarget.of(PresetUploader.KappaLol, null), replyTo)
        sender.text = TextFieldValue(caption)
        sender.send()
        scope.runCurrent()
        assertFalse(sender.isOpen)
    }

    private fun refuse(channel: String = XQC) = composer.onRefused(Refusal(channel, lastSendId))

    @Test
    fun thePageThatOpensIsToldOfThePictures() {
        showBoth()
        sendPicture("look")
        assertEquals(BOTH, shownBy[lastSendId])
        showChannel(FORSEN)
        sendPicture("look")
        assertEquals(XQC, shownBy[lastSendId])
    }

    @Test
    fun captionLinkAndReplyComeBackIntoTheChatThatOpened() {
        showChannel(XQC)
        composer.startReply(question)
        sendPicture("look at this", replyTo = question)
        assertNull(composer.replyTo)

        refuse()
        assertEquals("look at this $LINK", composer.input.text)
        assertEquals("q1", composer.replyTo?.id)
    }

    @Test
    fun theTextComesBackIntoTheCombinedChatItWasSentFrom() {
        showBoth()
        composer.selectSendChannel(FORSEN)
        sendPicture("look at this", replyTo = question)
        assertEquals("the chat stays on it", BOTH, composer.pageShowing(XQC))

        refuse()
        assertEquals("look at this $LINK", composer.input.text)
        assertEquals("the next try goes to the same channel", XQC, composer.sendChannel)
        assertEquals("q1", composer.replyTo?.id)
    }

    @Test
    fun theTextWaitsInTheCombinedChatWhenTheUserGoesOn() {
        showBoth()
        composer.selectSendChannel(FORSEN)
        sendPicture("look at this")
        showChannel(XQC)
        refuse()
        assertEquals("", composer.input.text)
        assertEquals(setOf(BOTH), composer.draftPages)

        showBoth()
        assertEquals("look at this $LINK", composer.input.text)
        assertEquals(XQC, composer.sendChannel)
    }

    /** Twitch may answer before the chat has turned to the channel, and the user may go on to another. */
    @Test
    fun theTextWaitsOnItsChannelsPage() {
        showChannel(FORSEN)
        assertEquals(XQC, composer.pageShowing(XQC))
        sendPicture("look at this")
        refuse()
        assertEquals("", composer.input.text)
        assertEquals(setOf(XQC), composer.draftPages)

        showChannel(XQC)
        assertEquals("look at this $LINK", composer.input.text)
        assertEquals(XQC, composer.sendChannel)
    }

    @Test
    fun whatIsBeingWrittenThereStays() {
        showChannel(XQC)
        composer.input = TextFieldValue("half a sen", TextRange(10))
        sendPicture("look at this")
        refuse()
        assertEquals("half a sen", composer.input.text)

        sendPicture("look at this")
        showChannel(FORSEN)
        refuse()
        showChannel(XQC)
        assertEquals("half a sen", composer.input.text)
    }

    @Test
    fun theTextWaitsForTheAccountItWasWrittenAs() {
        showChannel(XQC)
        sendPicture("as me")
        composer.useAccount("second", setOf("me", "second"))
        refuse()
        assertEquals("", composer.input.text)

        composer.useAccount("me", setOf("me", "second"))
        assertEquals("as me $LINK", composer.input.text)
    }

    @Test
    fun aCaptionThatRanAsACommandDoesNotComeBack() {
        showChannel(XQC)
        composer.sentPictures(SentPictures(XQC, "/ban someone", null, "id", "me"))
        composer.onRefused(Refusal(XQC, "id"))
        assertEquals("", composer.input.text)
    }

    @Test
    fun slowModesWaitGoesOnWhenItIsWhyThePictureWasRefused() {
        slowSeconds = 30
        showChannel(XQC)
        composer.input = TextFieldValue("first")
        composer.send()
        scope.runCurrent()
        sendPicture("too soon")
        refuse()
        assertNotNull(composer.sendWait)
        assertEquals("too soon $LINK", composer.input.text)
    }

    private companion object {
        const val FORSEN = "forsen"
        const val XQC = "xqc"
        const val BOTH = "#both"
        const val LINK = "https://kappalol.com/AbCdE"
    }
}
