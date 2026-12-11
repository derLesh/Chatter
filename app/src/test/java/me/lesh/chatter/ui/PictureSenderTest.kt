package me.lesh.chatter.ui

import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.upload.CustomUploader
import me.lesh.chatter.upload.Deletion
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.UploadedPicture
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadHost
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploaderSetup
import me.lesh.chatter.upload.UploaderStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** Sending a picture: one tap uploads and sends, and nothing is uploaded twice. */
@OptIn(ExperimentalCoroutinesApi::class)
class PictureSenderTest {
    private val picture = Picture(File("shared.png"), "image/png")
    private val online = UploadedPicture("https://kappalol.com/AbCdE", Deletion("https://kappalol.com/api/delete?key=k", inBrowser = false))

    /** Hands every upload and message to the test, which decides how each one ends. */
    private class ControlledOutbox : PictureOutbox {
        val uploads = ArrayDeque<CompletableDeferred<UploadedPicture>>()
        val sends = ArrayDeque<Pair<String, CompletableDeferred<SendResult>>>()
        val remembered = mutableListOf<UploadedPicture>()
        val reported = mutableListOf<SendResult>()
        val discarded = mutableListOf<Picture>()
        val sentAs = mutableListOf<String?>()
        override var account: String? = "me"

        override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit): UploadedPicture =
            CompletableDeferred<UploadedPicture>().also(uploads::addLast).await()

        override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) {
            remembered += uploaded
        }

        override suspend fun send(channel: String, text: String, account: String?): SendResult {
            sentAs += account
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
    private val sender = PictureSender(scope, outbox) { sentTo += it }

    private fun openAndType(text: String = "look at this") {
        sender.open(picture, "forsen", kappa)
        sender.text = TextFieldValue(text)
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
    fun aPictureGoesOutWithoutText() {
        openAndType("")
        sender.send()
        scope.runCurrent()
        outbox.uploads.removeFirst().complete(online)
        scope.runCurrent()
        assertEquals("forsen: https://kappalol.com/AbCdE", outbox.sends.removeFirst().first)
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
        assertEquals(online, sender.uploaded)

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
        sender.open(Picture(file, "image/png"), "xqc", catbox)
        sender.text = TextFieldValue("hi")
        val saved = sender.save()

        val again = PictureSender(scope, ControlledOutbox()) {}
        again.restore(saved!!) { id -> catbox.takeIf { it.id == id } }
        scope.runCurrent()
        assertEquals(file, again.picture?.file)
        assertEquals("hi", again.text.text)
        assertEquals("xqc", again.channel)
        assertEquals(catbox, again.uploader)
        assertNull(again.uploaded)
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
            sites, scope, io = StandardTestDispatcher(scope.testScheduler),
            encrypt = { it }, decrypt = { Decrypted.Plain(it) },
        )
        return PictureSender(scope, outbox) {}.apply {
            restore(AppJson.encodeToString(SavedPicture(file.path, "image/png", "hi", "xqc", site, link))) {
                store.stored().targetOrDefault(it, default)
            }
        }
    }

    @Test
    fun nothingIsSavedWithoutPicture() {
        assertNull(sender.save())
    }
}
