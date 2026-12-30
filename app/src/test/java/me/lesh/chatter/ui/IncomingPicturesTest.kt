package me.lesh.chatter.ui

import android.net.Uri
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureFiles
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** Copying pictures in takes a moment, and whatever the user does meanwhile, none is lost without a word. */
@OptIn(ExperimentalCoroutinesApi::class)
class IncomingPicturesTest {
    private val scope = TestScope()
    private val site = UploadTarget.of(PresetUploader.KappaLol, null)!!
    private val copying = ArrayDeque<CompletableDeferred<Picture>>()
    private val discarded = mutableListOf<String>()
    private val told = mutableListOf<Int>()
    private val sent = mutableListOf<String>()
    private var chat = "first"
    private var reply: ChatItem? = null

    private val files = object : PictureFiles {
        override fun photoTarget() = File("camera.jpg")
        override fun discardPhoto(photo: File) = Unit
        override fun discard(picture: Picture) { discarded += picture.file.name }
        override suspend fun copy(uri: Uri, removeInfo: Boolean, shrinkTooLarge: Boolean) = nextCopy()
        override suspend fun copyPhoto(photo: File, removeInfo: Boolean, shrinkTooLarge: Boolean) = nextCopy()
        private suspend fun nextCopy() = CompletableDeferred<Picture>().also(copying::addLast).await()
    }

    private val outbox = object : PictureOutbox {
        override var account: String? = "me"
        override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) =
            UploadedPicture("https://kappa.lol/${picture.file.nameWithoutExtension}", null)
        override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) = Unit
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult {
            sent += "$channel: $text"
            return SendResult.Ok
        }
        override suspend fun report(result: SendResult) = Unit
        override fun discard(picture: Picture) = files.discard(picture)
    }

    private val sender: PictureSender = PictureSender(scope, outbox, stillComing = { input.awaited }) { }
    private val input: PictureInput = PictureInput(
        scope, files,
        open = sender::open,
        openSession = { sender.session.takeIf { sender.isOpen } },
        add = sender::add,
        room = { sender.room },
        tellOnScreen = { told += it.text },
        channels = MutableStateFlow(listOf("first", "second")),
        sendChannel = { chat },
        replyTo = { reply },
        removeInfo = { true },
        shrink = { false },
        defaultUploader = { site },
        tell = { told += it.text },
    )

    private fun question(id: String, channel: String) = ChatItem(id = id, channel = channel, kind = MessageKind.Chat, timestamp = 0, text = "?")

    private fun pick(count: Int = 1) {
        input.openPicked(List(count) { Uri.EMPTY })
        scope.runCurrent()
    }

    private fun share() {
        input.openShared(listOf(Uri.EMPTY))
        scope.runCurrent()
    }

    private fun takePhoto() {
        input.openPhoto(File("camera.jpg"), taken = true)
        scope.runCurrent()
    }

    /** The copy begun at [place] among those still running arrives as [name]. */
    private fun copied(name: String, place: Int = 0) {
        copying.removeAt(place).complete(Picture(File(name), "image/jpeg"))
        scope.runCurrent()
    }

    private fun send() {
        sender.send()
        scope.runCurrent()
    }

    private fun openPictures() = sender.pictures.map { it.picture.file.name }

    @Test
    fun sendWaitsForAPhotoStillBeingCopied() {
        pick()
        copied("one.jpg")
        sender.text = TextFieldValue("both of them")
        takePhoto()
        assertEquals(1, sender.awaited)
        send()
        assertTrue(sent.isEmpty())

        copied("photo.jpg")
        assertEquals(0, sender.awaited)
        send()
        assertEquals(listOf("first: both of them https://kappa.lol/one https://kappa.lol/photo"), sent)
    }

    @Test
    fun aCopyThatFailsEndsTheWait() {
        pick()
        copied("one.jpg")
        pick()
        copying.removeFirst().completeExceptionally(IOException("gone"))
        scope.runCurrent()
        assertEquals(listOf(R.string.picture_unreadable), told)
        send()
        assertEquals(1, sent.size)
    }

    @Test
    fun aCopyThatNeverEndsHoldsSendOnlyForAWhile() {
        pick()
        copied("one.jpg")
        pick()
        scope.advanceTimeBy(PictureInput.LONGEST_WAIT_MS + 1)
        assertEquals(listOf(R.string.picture_still_loading), told)
        send()
        assertEquals(listOf("first: https://kappa.lol/one"), sent)
    }

    @Test
    fun aPictureThatTookTooLongStillJoins() {
        pick()
        copied("one.jpg")
        pick()
        scope.advanceTimeBy(PictureInput.LONGEST_WAIT_MS + 1)
        copied("two.jpg")
        assertEquals(listOf("one.jpg", "two.jpg"), openPictures())
    }

    /** With a notification tapped before the photo was there. */
    @Test
    fun aPhotoStillBeingCopiedJoinsTheMessageThatMadeWay() {
        pick()
        copied("one.jpg")
        takePhoto()
        sender.makeWay(editUnsaved = false)
        input.acknowledgeOpen()
        copied("photo.jpg")
        assertFalse(sender.isOpen)
        assertFalse(input.opened.value)
        assertEquals(listOf("one.jpg", "photo.jpg"), sender.kept.single().pictures.map { it.picture.file.name })
        assertTrue(discarded.isEmpty())
    }
}
