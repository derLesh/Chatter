package me.lesh.chatter.ui

import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.R
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.net.AnswerLostException
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.upload.CustomUploader
import me.lesh.chatter.upload.Deletion
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadHost
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import me.lesh.chatter.upload.UploaderSetup
import me.lesh.chatter.upload.UploaderStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** Sending pictures: one tap uploads them one after another and sends, and nothing is uploaded twice. */
@OptIn(ExperimentalCoroutinesApi::class)
class PictureSenderTest {
    private val picture = Picture(File("shared.png"), "image/png")
    private val online = UploadedPicture("https://kappalol.com/AbCdE", Deletion("https://kappalol.com/api/delete?key=k", inBrowser = false))

    /** Hands every upload and message to the test, which decides how each one ends. */
    private class ControlledOutbox : PictureOutbox {
        val uploads = ArrayDeque<CompletableDeferred<UploadedPicture>>()
        val sends = ArrayDeque<Pair<String, CompletableDeferred<SendResult>>>()
        val remembered = mutableListOf<UploadedPicture>()
        var whileRemembering = {}
        val reported = mutableListOf<SendResult>()
        val discarded = mutableListOf<Picture>()
        val sentAs = mutableListOf<String?>()
        val answered = mutableListOf<String?>()
        override var account: String? = "me"

        override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit): UploadedPicture =
            CompletableDeferred<UploadedPicture>().also(uploads::addLast).await()

        override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) {
            remembered += uploaded
            whileRemembering()
        }

        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult {
            sentAs += account
            answered += replyTo?.id
            return CompletableDeferred<SendResult>().also { sends.addLast("$channel: $text" to it) }.await()
        }

        override suspend fun report(result: SendResult) {
            reported += result
        }

        override fun discard(picture: Picture) {
            discarded += picture
        }
    }

    private val kappa = UploadTarget.of(PresetUploader.KappaLol, null)!!
    private val catbox = UploadTarget.of(PresetUploader.Catbox, null)!!

    private val scope = TestScope()
    private val outbox = ControlledOutbox()
    private val sentTo = mutableListOf<String>()
    private val answersSent = mutableListOf<String?>()
    private val sender = PictureSender(scope, outbox) { message ->
        sentTo += message.channel
        answersSent += message.replyTo?.id
    }
    private val question = ChatItem(
        id = "q1",
        channel = "forsen",
        kind = MessageKind.Chat,
        timestamp = 0,
        login = "asker",
        displayName = "Asker",
        text = "who is winning?",
    )

    internal fun captioned(text: String): PictureSender {
        openAndType(text)
        return sender
    }

    private fun openAndType(text: String = "look at this") {
        sender.open(listOf(picture), "forsen", kappa)
        sender.text = TextFieldValue(text)
    }

    private fun messageOf(typed: String): String {
        openAndType(typed)
        return sender.messageWith(listOf("https://kappa.lol/a"))
    }

    @Test
    fun aTextThatStartsLikeACommandGoesOutAsAMessage() {
        assertEquals("https://kappa.lol/a /ban troll", messageOf("/ban troll"))
        assertEquals("https://kappa.lol/a /shrug", messageOf("/shrug"))
        assertEquals("try /ban https://kappa.lol/a", messageOf("try /ban"))
        assertEquals("/me waves https://kappa.lol/a", messageOf("/me waves"))
        assertEquals("/me https://kappa.lol/a", messageOf("/me"))
    }

    @Test
    fun sendUploadsThenSendsTheTextWithTheLinkAndCloses() {
        openAndType()
        sender.send()
        scope.runCurrent()
        assertTrue(sender.step is PictureStep.Uploading)

        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        assertEquals(PictureStep.Sending, sender.step)
        assertEquals(listOf(online), outbox.remembered)
        val (message, result) = outbox.sends.removeFirst()
        assertEquals("forsen: look at this https://kappalol.com/AbCdE", message)

        result.complete(SendResult.Ok)
        scope.runCurrent()
        assertFalse(sender.isOpen)
        assertEquals(listOf("forsen"), sentTo)
        assertEquals(listOf(picture), outbox.discarded)
    }

    @Test
    fun anUploadThatMayHaveGoneThroughIsNotCalledUnconnected() {
        openAndType()
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().completeExceptionally(AnswerLostException(IOException("timeout")))
        scope.runCurrent()
        assertEquals(PictureStep.UploadFailed(UploadFailure.NotConfirmed), sender.step)
    }

    @Test
    fun closingWhileTheLastUploadIsKeptSendsNothing() {
        openAndType()
        outbox.whileRemembering = { sender.close() }
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        assertEquals(listOf(online), outbox.remembered)
        assertTrue(outbox.sends.isEmpty())
    }

    @Test
    fun aPictureGoesOutAsTheReplyItWasPickedFor() {
        sender.open(listOf(picture), "forsen", kappa, question)
        sender.send()
        // On its way already, so it stays the answer it was sent as.
        sender.cancelReply()
        assertEquals(question, sender.replyTo)
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        assertEquals(listOf<String?>("q1"), outbox.answered)

        outbox.sends.removeFirst().second.complete(SendResult.Ok)
        scope.runCurrent()
        assertEquals(listOf<String?>("q1"), answersSent)
        assertNull(sender.replyTo)
    }

    @Test
    fun aReplyStaysInTheChannelOfItsMessage() {
        sender.open(listOf(picture), "forsen", kappa, question)
        sender.selectChannel("forsen")
        assertEquals(question, sender.replyTo)
        sender.selectChannel("xqc")
        assertNull(sender.replyTo)

        sender.open(listOf(picture), "xqc", kappa, question)
        assertNull(sender.replyTo)
    }

    @Test
    fun aCanceledReplySendsThePictureAsAMessageOfItsOwn() {
        sender.open(listOf(picture), "forsen", kappa, question)
        sender.cancelReply()
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        assertEquals(listOf<String?>(null), outbox.answered)
    }

    @Test
    fun aRefusedMessageIsSentAgainWithoutUploadingAgain() {
        openAndType()
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        outbox.sends.removeFirst().second.complete(SendResult.NotConnected)
        scope.runCurrent()
        assertEquals(PictureStep.NotSent, sender.step)
        assertEquals(listOf(SendResult.NotConnected), outbox.reported)
        assertTrue(sender.isOpen)

        sender.send()
        scope.runCurrent()
        assertTrue(outbox.uploads.isEmpty())
        assertEquals(PictureStep.Sending, sender.step)
        assertEquals(1, outbox.sends.size)
    }

    @Test
    fun aSecondTapUploadsNothingMore() {
        openAndType()
        sender.send()
        sender.send()
        scope.runCurrent()
        assertEquals(1, outbox.uploads.size)
    }

    /** An upload takes a while; the account may change meanwhile, by hand or because a login ran out. */
    @Test
    fun theLinkGoesOutAsTheAccountOfTheTap() {
        openAndType()
        sender.send()
        scope.runCurrent()
        outbox.account = "second"
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        assertEquals(listOf<String?>("me"), outbox.sentAs)

        // The chat sends nothing for an account that is no longer active.
        outbox.sends.removeFirst().second.complete(SendResult.NotConnected)
        scope.runCurrent()
        assertEquals(PictureStep.NotSent, sender.step)
        assertTrue(sender.isOpen)
        assertEquals(online, sender.pictures.single().uploaded)

        sender.send()
        scope.runCurrent()
        assertTrue(outbox.uploads.isEmpty())
        assertEquals(listOf("me", "second"), outbox.sentAs)
    }

    @Test
    fun aFailedUploadSaysWhyAndKeepsEverything() {
        openAndType()
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().completeExceptionally(IOException("offline"))
        scope.runCurrent()
        assertEquals(PictureStep.UploadFailed(UploadFailure.NoConnection), sender.step)
        assertEquals("look at this", sender.text.text)
        assertTrue(outbox.remembered.isEmpty())

        // Another site may be tried; then Send uploads anew.
        sender.selectUploader(catbox)
        assertEquals(PictureStep.Ready, sender.step)
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().completeExceptionally(HttpException(502, "Bad gateway"))
        scope.runCurrent()
        assertEquals(PictureStep.UploadFailed(UploadFailure.SiteError), sender.step)
    }

    @Test
    fun cancellingAnUploadSendsNothing() {
        openAndType()
        sender.send()
        scope.runCurrent()
        sender.cancel()
        scope.runCurrent()
        assertEquals(PictureStep.Ready, sender.step)
        assertTrue(outbox.sends.isEmpty())
        assertTrue(sender.isOpen)
    }

    /** Once online, the picture stays where it is: the site cannot change any more. */
    @Test
    fun theSiteIsFixedOnceUploaded() {
        openAndType()
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        outbox.sends.removeFirst().second.complete(SendResult.RateLimited)
        scope.runCurrent()
        sender.selectUploader(catbox)
        assertEquals(kappa, sender.uploader)
    }

    @Test
    fun anOpenPictureComesBackAfterTheAppWasEnded() {
        val file = File.createTempFile("picture", ".png").apply { deleteOnExit() }
        sender.open(listOf(Picture(file, "image/png")), "xqc", catbox, question.copy(channel = "xqc"))
        sender.text = TextFieldValue("hi")
        val saved = sender.save()

        val again = PictureSender(scope, ControlledOutbox()) { }
        again.restore(saved!!) { id -> catbox.takeIf { it.id == id } }
        scope.runCurrent()
        assertEquals(file, again.pictures.single().picture.file)
        assertEquals("hi", again.text.text)
        assertEquals("xqc", again.channel)
        assertEquals("q1", again.replyTo?.id)
        assertEquals(catbox, again.uploader)
        assertNull(again.pictures.single().uploaded)
    }

    @Test
    fun changesLostInTheEditorAreToldOnTheWayBack() {
        val file = File.createTempFile("picture", ".png").apply { deleteOnExit() }
        sender.open(listOf(Picture(file, "image/png")), "xqc", catbox)
        val again = PictureSender(scope, ControlledOutbox()) { }
        again.restore(sender.save()!!) { catbox }
        assertNull(again.notice)
        again.restore(sender.save(editUnsaved = true)!!) { catbox }
        assertEquals(R.string.picture_edit_lost, again.notice?.text)
    }

    /** The file with the sites is read in the background, so right after the start they are not there yet. */
    @Test
    fun aRestoredPictureWaitsForItsOwnSite() {
        val own = CustomUploader("mine", UploadHost("https://img.example/upload", "file", "link"))
        val again = restoredTo("mine", UploaderSetup(custom = listOf(own)))
        assertTrue(again.isOpen)
        assertFalse(again.canSend)
        again.send()

        scope.runCurrent()
        assertEquals(UploadTarget.of(own), again.uploader)
        assertTrue(again.canSend)
    }

    @Test
    fun aRestoredPictureKeepsTheKeyOfItsSite() {
        val again = restoredTo("catbox.moe", UploaderSetup(keys = mapOf("catbox.moe" to "hash")))
        scope.runCurrent()
        assertEquals(UploadTarget.of(PresetUploader.Catbox, "hash"), again.uploader)
    }

    @Test
    fun aRestoredPictureGoesToTheDefaultOnceItsSiteIsGone() {
        val again = restoredTo("removed", UploaderSetup(), default = "nuuls.com")
        scope.runCurrent()
        assertEquals("nuuls.com", again.uploader?.id)
    }

    @Test
    fun aPictureAlreadyOnlineIsSentWithoutASite() {
        val again = restoredTo("removed", UploaderSetup(), link = online.link)
        again.send()
        scope.runCurrent()
        assertEquals("xqc: hi https://kappalol.com/AbCdE", outbox.sends.removeFirst().first)
        assertTrue(outbox.uploads.isEmpty())
    }

    /** A window brought back with a picture for [site], while [stored] still waits to be read. */
    private fun restoredTo(site: String, stored: UploaderSetup, default: String = "kappalol.com", link: String? = null): PictureSender {
        val file = File.createTempFile("picture", ".png").apply { deleteOnExit() }
        val sites = File.createTempFile("uploaders", ".json").apply { deleteOnExit() }
        sites.writeText(AppJson.encodeToString(stored))
        val store = UploaderStore(
            sites,
            scope,
            io = StandardTestDispatcher(scope.testScheduler),
            encrypt = { it },
            decrypt = { Decrypted.Plain(it) },
        )
        return PictureSender(scope, outbox) { }.apply {
            restore(AppJson.encodeToString(SavedPictures(listOf(SavedPicture(file.path, "image/png", link)), 0, "hi", "xqc", site))) {
                store.stored().targetOrDefault(it, default)
            }
        }
    }

    @Test
    fun nothingIsSavedWithoutPicture() {
        assertNull(sender.save())
    }

    private val second = Picture(File("second.png"), "image/png")
    private val third = Picture(File("third.png"), "image/png")
    private val secondOnline = UploadedPicture("https://kappalol.com/FgHiJ", null)

    @Test
    fun severalPicturesAreUploadedOneAfterAnotherAndGoOutInOneMessage() {
        sender.open(listOf(picture, second), "forsen", kappa)
        sender.text = TextFieldValue("both")
        sender.send()
        scope.runCurrent()
        assertEquals(1, outbox.uploads.size)
        assertEquals(PictureStep.Uploading(1, 2, 0f), sender.step)
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        assertEquals(PictureStep.Uploading(2, 2, 0f), sender.step)
        outbox.uploads.removeFirst().complete(secondOnline)
        scope.runCurrent()
        assertEquals(listOf(online, secondOnline), outbox.remembered)
        assertEquals("forsen: both https://kappalol.com/AbCdE https://kappalol.com/FgHiJ", outbox.sends.removeFirst().first)
    }

    @Test
    fun aFailureHalfwayKeepsWhatIsOnlineAndUploadsOnlyTheRestAgain() {
        sender.open(listOf(picture, second), "forsen", kappa)
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        outbox.uploads.removeFirst().completeExceptionally(IOException("offline"))
        scope.runCurrent()
        assertEquals(PictureStep.UploadFailed(UploadFailure.NoConnection), sender.step)
        assertEquals(listOf(online, null), sender.pictures.map { it.uploaded })

        sender.send()
        scope.runCurrent()
        // Counted among all pictures, so the one left is the second of two.
        assertEquals(PictureStep.Uploading(2, 2, 0f), sender.step)
        outbox.uploads.removeFirst().complete(secondOnline)
        scope.runCurrent()
        assertTrue(outbox.uploads.isEmpty())
        assertEquals("forsen: https://kappalol.com/AbCdE https://kappalol.com/FgHiJ", outbox.sends.removeFirst().first)
    }

    /** Before the upload each link counts as [PictureSender.LINK_ROOM]; a longer one only shows once online. */
    @Test
    fun linksLongerThanExpectedStopTheMessageBeforeTwitchCutsIt() {
        sender.open(listOf(picture), "forsen", kappa)
        sender.text = TextFieldValue("a".repeat(450))
        assertEquals(PictureSender.LINK_ROOM + 1, sender.attachedLength)
        sender.send()
        scope.runCurrent()
        val long = UploadedPicture("https://img.example/" + "x".repeat(60), null)
        outbox.uploads.removeFirst().complete(long)
        scope.runCurrent()
        assertEquals(PictureStep.TooLong, sender.step)
        assertTrue(outbox.sends.isEmpty())
        assertEquals(long.link.length + 1, sender.attachedLength)

        sender.text = TextFieldValue("short")
        sender.send()
        scope.runCurrent()
        assertTrue(outbox.uploads.isEmpty())
        assertEquals("forsen: short ${long.link}", outbox.sends.removeFirst().first)
    }

    @Test
    fun addedPicturesShowAndStopAtTheLimit() {
        sender.open(listOf(picture), "forsen", kappa)
        sender.add(listOf(second), sender.session)
        assertEquals(listOf(picture, second), sender.pictures.map { it.picture })
        assertEquals(1, sender.shown)
        assertNull(sender.notice)

        val many = (1..PictureSender.MAX_PICTURES).map { Picture(File("$it.png"), "image/png") }
        sender.add(many, sender.session)
        assertEquals(PictureSender.MAX_PICTURES, sender.pictures.size)
        assertEquals(0, sender.room)
        // What did not fit is let go at once, with a word why.
        assertEquals(many.drop(PictureSender.MAX_PICTURES - 2), outbox.discarded)
        assertEquals(R.string.picture_limit, sender.takeNotice()?.text)
        assertNull(sender.notice)
    }

    @Test
    fun removingAPictureLetsItGoAndTheLastOneCloses() {
        sender.open(listOf(picture, second, third), "forsen", kappa)
        sender.show(2)
        sender.remove(2)
        assertEquals(listOf(picture, second), sender.pictures.map { it.picture })
        assertEquals(1, sender.shown)
        assertEquals(listOf(third), outbox.discarded)

        sender.remove(0)
        assertEquals(0, sender.shown)
        sender.remove(0)
        assertFalse(sender.isOpen)
        assertEquals(listOf(third, picture, second), outbox.discarded)
    }

    @Test
    fun nothingChangesWhileUploading() {
        sender.open(listOf(picture, second), "forsen", kappa)
        sender.send()
        scope.runCurrent()
        sender.remove(0)
        sender.add(listOf(third), sender.session)
        assertEquals(listOf(picture, second), sender.pictures.map { it.picture })
        assertEquals(listOf(third), outbox.discarded)
    }

    /** A pick still being copied when the pictures were closed, or others shared in, must not join them. */
    @Test
    fun picturesCopiedForPicturesSinceClosedAreLetGo() {
        sender.open(listOf(picture), "forsen", kappa)
        val before = sender.session
        sender.open(listOf(second), "forsen", kappa)
        sender.add(listOf(third), before)
        assertEquals(listOf(second), sender.pictures.map { it.picture })
        assertEquals(listOf(picture, third), outbox.discarded)
    }

    /** The network reports progress on its own thread, possibly once more after a cancel. */
    @Test
    fun progressReportedAfterACancelLeavesTheScreenIdle() {
        var report: (Float) -> Unit = {}
        val slow = object : PictureOutbox by outbox {
            override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit): UploadedPicture {
                report = onProgress
                return outbox.upload(picture, target, onProgress)
            }
        }
        val sender = PictureSender(scope, slow) { }
        sender.open(listOf(picture), "forsen", kappa)
        sender.send()
        scope.runCurrent()
        report(0.4f)
        scope.runCurrent()
        assertEquals(PictureStep.Uploading(1, 1, 0.4f), sender.step)

        sender.cancel()
        report(0.6f)
        scope.runCurrent()
        assertEquals(PictureStep.Ready, sender.step)
        assertFalse(sender.isBusy)
    }

    @Test
    fun shortenedTextClearsTheWordThatItIsTooLong() {
        sender.open(listOf(picture), "forsen", kappa)
        sender.text = TextFieldValue("a".repeat(450))
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(UploadedPicture("https://img.example/" + "x".repeat(60), null))
        scope.runCurrent()
        assertEquals(PictureStep.TooLong, sender.step)

        sender.text = TextFieldValue("short")
        assertEquals(PictureStep.Ready, sender.step)
    }

    /** "link1 link2" has no space before the first link. */
    @Test
    fun linksAloneCountNoSpaceBeforeTheFirst() {
        sender.open(listOf(picture, second), "forsen", kappa)
        assertEquals(2 * PictureSender.LINK_ROOM + 1, sender.attachedLength)
        sender.text = TextFieldValue("hi")
        assertEquals(2 * PictureSender.LINK_ROOM + 2, sender.attachedLength)
    }

    @Test
    fun severalPicturesComeBackAfterTheAppWasEnded() {
        val files = (1..2).map { File.createTempFile("picture", ".png").apply { deleteOnExit() } }
        sender.open(files.map { Picture(it, "image/png") }, "xqc", catbox)
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        sender.cancel()
        sender.show(1)
        val saved = sender.save()

        val again = PictureSender(scope, ControlledOutbox()) { }
        again.restore(saved!!) { catbox }
        scope.runCurrent()
        assertEquals(files, again.pictures.map { it.picture.file })
        assertEquals(listOf(online, null), again.pictures.map { it.uploaded })
        assertEquals(1, again.shown)
        assertEquals(PictureStep.Ready, again.step)
    }
}
