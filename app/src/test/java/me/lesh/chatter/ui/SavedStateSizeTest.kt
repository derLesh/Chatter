package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.test.TestScope
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.ui.inbox.WhisperDrafts
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What the window hands to Android on leaving, with a long text pasted into each input. Android closes
 * the app when all of it together does not fit into one Binder call of 1 MB, two bytes a character:
 * https://developer.android.com/reference/android/os/TransactionTooLargeException
 */
class SavedStateSizeTest {
    /** As long as the log Chatter itself copies at most; see LogReport.CLIPBOARD_CHARS. */
    private val log = "12:34:56 D/Chat: Loaded the list of a channel\n".repeat(4_348)

    private val chat = object : Outbox {
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) = SendResult.Ok
        override fun slowSeconds(channel: String) = 0
        override suspend fun report(result: SendResult) = Unit
    }

    private val pictures = object : PictureOutbox {
        override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = UploadedPicture("https://example.com/a", null)
        override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) = Unit
        override val account = "me"
        override suspend fun send(channel: String, text: String, replyTo: ChatItem?, account: String?) = SendResult.Ok
        override suspend fun report(result: SendResult) = Unit
        override fun discard(picture: Picture) = Unit
    }

    private fun assertFits(what: String, vararg saved: String?) {
        val bytes = saved.sumOf { it.orEmpty().length } * 2
        assertTrue("$what saves $bytes bytes", bytes < MOST_BYTES)
    }

    private fun composer() = Composer(TestScope(), chat).apply { useAccount("me", setOf("me")) }

    private fun Composer.write(channel: String, text: String) {
        show(channel, listOf(channel))
        input = TextFieldValue(text, TextRange(text.length))
    }

    /** The text of each channel after Android ended the app. */
    private fun Composer.restarted(vararg channels: String): Map<String, String> {
        val after = Composer(TestScope(), chat).also { after -> save()?.let(after::restore) }
        after.useAccount("me", setOf("me"))
        return channels.associateWith { after.show(it, listOf(it)); after.input.text }.filterValues { it.isNotEmpty() }
    }

    private fun captioned(text: String) = PictureSender(TestScope(), pictures) { _, _ -> }.apply {
        open(listOf(Picture(File("a.png"), "image/png")), "one", uploader = null)
        this.text = TextFieldValue(text)
    }

    @Test
    fun hugeTextsInEveryInputFitTogether() {
        val composer = composer().apply { listOf("one", "two", "three").forEach { write(it, log) } }
        val whispers = WhisperDrafts()
        repeat(5) { whispers["me", WhisperPartner("bob$it", null)] = TextFieldValue("a".repeat(200_000)) }
        val room = SavedRoom()
        assertFits("the window", captioned(log).save(room = room), composer.save(room), whispers.save(room))
    }

    @Test
    fun aMillionCharactersInOneInputFit() {
        val million = "a".repeat(1_000_000)
        assertFits("the chat", composer().apply { write("one", million) }.save())
        assertFits("the caption", captioned(million).save())
        assertFits("the inbox", WhisperDrafts().apply { set("me", WhisperPartner("eve", null), TextFieldValue(million)) }.save())
    }

    /** In JSON these take two and six characters each. */
    @Test
    fun charactersThatGrowWhenSavedFit() {
        assertFits("the chat", composer().apply { write("one", "\"".repeat(200_000)) }.save())
        assertFits("the caption", captioned("\u0001".repeat(200_000)).save())
    }

    @Test
    fun theLogOnScreenIsKeptBeforeAnother() {
        val composer = composer().apply {
            write("one", log)
            write("two", "see you")
            write("three", log)
        }
        assertEquals(mapOf("two" to "see you", "three" to log), composer.restarted("one", "two", "three"))
    }

    @Test
    fun aTextTooLongToSaveCostsNoOther() {
        val composer = composer().apply {
            write("one", "see you")
            write("two", "a".repeat(400_000))
        }
        assertEquals(mapOf("one" to "see you"), composer.restarted("one", "two"))
        assertEquals("a text is only left out of what is saved", 400_000, composer.input.text.length)
    }

    private companion object {
        /** Half of the call, as the whole screen's state and every other running call share it. */
        const val MOST_BYTES = 500_000
    }
}
