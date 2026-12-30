package me.lesh.chatter.ui

import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A tapped notification closes the send screen, and its message waits for the user in the chat it was for. */
@OptIn(ExperimentalCoroutinesApi::class)
class KeptPicturesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val kappa = UploadTarget.of(PresetUploader.KappaLol, null)!!
    private val catbox = UploadTarget.of(PresetUploader.Catbox, null)!!
    private val scope = TestScope()

    private class RecordingOutbox : PictureOutbox {
        override var account: String? = "me"
        var sendsResult = SendResult.Ok
        val uploads = mutableListOf<String>()
        val sent = mutableListOf<String>()
        val discarded = mutableListOf<String>()
        override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit): UploadedPicture {
            uploads += "${picture.file.name} to ${target.name}"
            return UploadedPicture("https://img.example/${picture.file.name}", null)
        }
        override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) = Unit
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult {
            sent += "$account in $channel answers ${replyTo?.id}: $text"
            return sendsResult
        }
        override suspend fun report(result: SendResult) = Unit
        override fun discard(picture: Picture) { discarded += picture.file.name }
    }

    private val outbox = RecordingOutbox()
    private val sender = PictureSender(scope, outbox) { }
    private val question = ChatItem(id = "q1", channel = "first", kind = MessageKind.Chat, timestamp = 0, text = "who is winning?")

    private fun picture(name: String) = Picture(File(folder.root, name).apply { writeText(name) }, "image/png")

    private fun write(name: String, channel: String = "first", caption: String = "look") {
        sender.open(listOf(picture(name)), channel, catbox, question)
        sender.text = TextFieldValue(caption)
    }

    private fun makeWay(editUnsaved: Boolean = false) = sender.makeWay(editUnsaved)

    private fun PictureSender.goOnIn(channel: String) {
        goOn(keptFor(listOf(channel), "me")!!) { id -> listOf(kappa, catbox).firstOrNull { it.id == id } }
        scope.runCurrent()
    }

    private fun send(from: PictureSender = sender) {
        from.send()
        scope.runCurrent()
    }

    @Test
    fun aMessageThatMadeWayGoesOnAsItWas() {
        write("one")
        assertNotNull(makeWay())
        scope.runCurrent()
        assertFalse(sender.isOpen)
        assertTrue("nothing goes out by itself", outbox.sent.isEmpty() && outbox.uploads.isEmpty())
        assertTrue(outbox.discarded.isEmpty())

        sender.goOnIn("first")
        assertTrue(sender.kept.isEmpty())
        assertEquals("look", sender.text.text)
        send()
        assertEquals(listOf("one to ${catbox.name}"), outbox.uploads)
        assertEquals(listOf("me in first answers q1: look https://img.example/one"), outbox.sent)
        assertEquals("sent, so its file goes", listOf("one"), outbox.discarded)
    }

    @Test
    fun itIsOfferedOnlyInItsChatAndToItsAccount() {
        write("one")
        makeWay()
        assertNull(sender.keptFor(listOf("second"), "me"))
        assertNull(sender.keptFor(listOf("first"), "other"))
        assertNotNull(sender.keptFor(listOf("first"), "me"))
        assertNotNull("in a combined chat", sender.keptFor(listOf("second", "first"), "me"))
    }

    @Test
    fun whatAGuestPreparedIsThereAfterLoggingIn() {
        outbox.account = null
        write("one")
        makeWay()
        assertNotNull(sender.keptFor(listOf("first"), null))
        assertNotNull(sender.keptFor(listOf("first"), "me"))
    }

    @Test
    fun aMessageOnItsWayStaysOpen() {
        val waiting = CompletableDeferred<UploadedPicture>()
        val slow = object : PictureOutbox by outbox {
            override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = waiting.await()
        }
        val sender = PictureSender(scope, slow) { }
        sender.open(listOf(picture("one")), "first", kappa)
        send(sender)
        assertNull(sender.makeWay(editUnsaved = false))
        assertTrue(sender.isOpen)
        waiting.complete(UploadedPicture("https://img.example/one", null))
        scope.runCurrent()
        assertEquals(1, outbox.sent.size)
    }

    @Test
    fun aPictureAlreadyOnlineIsNotUploadedAgain() {
        outbox.sendsResult = SendResult.RateLimited
        write("one")
        send()
        assertEquals(PictureStep.NotSent, sender.step)
        makeWay()
        sender.goOnIn("first")
        assertEquals(PictureStep.NotSent, sender.step)
        send()
        assertEquals(1, outbox.uploads.size)
        assertEquals(2, outbox.sent.size)
    }

    @Test
    fun changesLostInTheEditorAreTold() {
        write("one")
        makeWay(editUnsaved = true)
        sender.goOnIn("first")
        assertEquals(R.string.picture_edit_lost, sender.notice?.text)
    }

    @Test
    fun itIsStillThereAfterAndroidEndedTheApp() {
        write("one")
        makeWay()
        val again = PictureSender(scope, outbox) { }
        again.restoreKept(sender.saveKept()!!)
        assertFalse(again.isOpen)
        assertNull(again.keptFor(listOf("first"), "other"))
        again.goOnIn("first")
        send(again)
        assertEquals(listOf("me in first answers q1: look https://img.example/one"), outbox.sent)
    }

    @Test
    fun aMessageWhosePicturesAndroidClearedIsNotOffered() {
        write("one")
        makeWay()
        val saved = sender.saveKept()!!
        File(folder.root, "one").delete()
        assertTrue(PictureSender(scope, outbox) { }.apply { restoreKept(saved) }.kept.isEmpty())
    }

    @Test
    fun severalWaitAndTheNewestIsOfferedFirst() {
        write("one")
        makeWay()
        write("two", caption = "second try")
        makeWay()
        sender.goOnIn("first")
        assertEquals("second try", sender.text.text)
        makeWay()
        sender.letGo(sender.keptFor(listOf("first"), "me")!!)
        assertEquals(listOf("two"), outbox.discarded)
        sender.goOnIn("first")
        assertEquals("look", sender.text.text)
    }

    @Test
    fun theFilesOfTheOldestGoWhenTooManyWait() {
        repeat(PictureSender.MAX_KEPT + 1) {
            write("$it")
            makeWay()
        }
        assertEquals(PictureSender.MAX_KEPT, sender.kept.size)
        assertEquals(listOf("0"), outbox.discarded)
    }

    @Test
    fun theFilesGoWithTheChannelAndTheAccount() {
        write("one", channel = "first")
        makeWay()
        write("two", channel = "second")
        makeWay()
        sender.keepAccounts(listOf("me", "other"))
        sender.keepChannels(listOf("second"))
        assertEquals(listOf("one"), outbox.discarded)
        sender.keepAccounts(listOf("other"))
        assertEquals(listOf("one", "two"), outbox.discarded)
        assertTrue(sender.kept.isEmpty())
    }

    @Test
    fun aSiteFoundLateDoesNotLandOnTheNextMessage() {
        write("one")
        makeWay()
        val found = CompletableDeferred<UploadTarget>()
        sender.goOn(sender.kept.single()) { found.await() }
        scope.runCurrent()
        sender.open(listOf(picture("two")), "first", null)
        found.complete(catbox)
        scope.runCurrent()
        assertNull(sender.uploader)
    }

    @Test
    fun aHugeTextThatWaitsStillFitsWhenTheAppIsLeft() {
        write("one", caption = "a".repeat(SavedRoom.CHARS + 1))
        makeWay()
        assertTrue(sender.saveKept()!!.length < 10_000)
    }
}
