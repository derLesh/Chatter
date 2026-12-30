package me.lesh.chatter.ui

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureFiles
import me.lesh.chatter.upload.PictureTooLargeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PictureInputTest {
    private val scope = TestScope()
    private val photo = File("camera.jpg")
    private val discarded = mutableListOf<File>()
    private val opened = mutableListOf<Pair<List<Picture>, String?>>()
    private val answered = mutableListOf<ChatItem?>()
    private val added = mutableListOf<List<Picture>>()
    private val toldOnScreen = mutableListOf<Int>()
    private var sendScreenOpen = false
    private var room = PictureSender.MAX_PICTURES
    private val messages = mutableListOf<Int>()
    private var tooLarge = false
    private var shrink = false
    private val question = ChatItem(id = "q1", channel = "first", kind = MessageKind.Chat, timestamp = 0, text = "who is winning?")
    private var chat: String? = "gone"
    private var reply: ChatItem? = question
    private val channels = MutableStateFlow(listOf("first", "second"))
    private val copying = ArrayDeque<CompletableDeferred<Picture>>()
    private val files = object : PictureFiles {
        override fun photoTarget() = photo
        override fun discardPhoto(photo: File) { discarded += photo }
        override fun discard(picture: Picture) { discarded += picture.file }
        override suspend fun copy(uri: Uri, removeInfo: Boolean, shrinkTooLarge: Boolean): Picture =
            copying.removeFirstOrNull()?.await() ?: Picture(photo, "image/jpeg")
        override suspend fun copyPhoto(photo: File, removeInfo: Boolean, shrinkTooLarge: Boolean): Picture {
            assertTrue(removeInfo)
            if (tooLarge && !shrinkTooLarge) throw PictureTooLargeException()
            return copying.removeFirstOrNull()?.await() ?: Picture(photo, "image/jpeg")
        }
    }
    private val input = PictureInput(
        scope, files,
        open = { pictures, channel, _, replyTo ->
            opened += pictures to channel
            answered += replyTo
        },
        openSession = { 7.takeIf { sendScreenOpen } },
        add = { pictures, session ->
            assertEquals(7, session)
            added += pictures
        },
        keep = { _, _, _, _ -> error("nothing else is open") },
        room = { room },
        tellOnScreen = { toldOnScreen += it.text },
        channels = channels,
        sendChannel = { chat },
        replyTo = { reply },
        removeInfo = { true },
        shrink = { shrink },
        defaultUploader = { null },
        tell = { messages += it.text },
    )

    @Test fun cancellingTheCameraDiscardsOnlyItsFile() {
        input.openPhoto(input.photoTarget(), taken = false)
        scope.runCurrent()
        assertEquals(listOf(photo), discarded)
        assertTrue(opened.isEmpty())
        assertTrue(messages.isEmpty())
    }

    @Test fun copiedPhotoOpensOnTheFirstChannelWhenTheSelectedOneIsGone() {
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        assertEquals(listOf(Picture(photo, "image/jpeg")) to "first", opened.single())
        assertTrue(input.opened.value)
        input.acknowledgeOpen()
        assertFalse(input.opened.value)
    }

    @Test fun onlyAPictureTakenInTheInputAnswersItsReply() {
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        input.openShared(listOf(Uri.EMPTY))
        scope.runCurrent()
        assertEquals(listOf(question, null), answered)
    }

    @Test fun failedCopyReportsTheReasonWithoutOpeningTheSendScreen() {
        tooLarge = true
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        assertEquals(listOf(R.string.picture_too_large), messages)
        assertTrue(opened.isEmpty())
        assertFalse(input.opened.value)
    }

    @Test fun aPhotoTooLargeComesInWhenPicturesAreShrunk() {
        tooLarge = true
        shrink = true
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        assertTrue(messages.isEmpty())
        assertEquals(1, opened.size)
    }

    @Test fun aPhotoJoinsThePicturesOpenOnTheSendScreen() {
        sendScreenOpen = true
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        assertEquals(listOf(listOf(Picture(photo, "image/jpeg"))), added)
        assertTrue(opened.isEmpty())
    }

    @Test fun aPhotoPastTheLimitIsLeftOutWithAWordWhyAndItsFileDeleted() {
        sendScreenOpen = true
        room = 0
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        assertTrue(added.isEmpty())
        assertEquals(listOf(R.string.picture_limit), messages)
        assertEquals(listOf(photo), discarded)
    }

    /** Only a message sent as the screen opens goes there; the chat would take it and then leave with it. */
    @Test fun aPictureThatCannotBeCopiedIsToldWhereTheUserIs() {
        tooLarge = true
        sendScreenOpen = true
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        assertTrue(added.isEmpty())
        assertTrue(toldOnScreen.isEmpty())
        assertEquals(listOf(R.string.picture_too_large), messages)
    }

    @Test fun aShareStillBeingCopiedDoesNotReplaceANewerOne() {
        val slow = CompletableDeferred<Picture>()
        copying += slow
        input.openShared(listOf(Uri.EMPTY))
        scope.runCurrent()
        input.openShared(listOf(Uri.EMPTY))
        scope.runCurrent()
        slow.complete(Picture(File("older.jpg"), "image/jpeg"))
        scope.runCurrent()
        assertEquals(listOf(photo), opened.single().first.map { it.file })
        assertEquals(listOf(File("older.jpg")), discarded)
    }

    /** Runs [comesIn] in the chat "first" and [meanwhile] before the picture is copied. */
    private fun whileCopying(comesIn: () -> Unit, meanwhile: () -> Unit) {
        val slow = CompletableDeferred<Picture>()
        copying += slow
        chat = "first"
        reply = question
        comesIn()
        scope.runCurrent()
        meanwhile()
        slow.complete(Picture(photo, "image/jpeg"))
        scope.runCurrent()
    }

    private val swipeOn = {
        chat = "second"
        reply = null
    }

    @Test fun aPictureGoesToTheChatItCameInWhenTheUserSwipesOn() {
        whileCopying({ input.openPicked(listOf(Uri.EMPTY)) }, swipeOn)
        whileCopying({ input.openPhoto(photo, taken = true) }, swipeOn)
        whileCopying({ input.openShared(listOf(Uri.EMPTY)) }, swipeOn)
        assertEquals(listOf("first", "first", "first"), opened.map { it.second })
        assertEquals("a share answers nothing", listOf(question, question, null), answered)
    }

    @Test fun aReplyStartedInTheNextChatIsNotTheOneThePictureAnswers() {
        val other = question.copy(id = "q2", channel = "second")
        whileCopying({ input.openPicked(listOf(Uri.EMPTY)) }) {
            chat = "second"
            reply = other
        }
        assertEquals(question, answered.single())
    }

    @Test fun aReplyCancelledWhileThePictureIsCopiedStaysCancelled() {
        whileCopying({ input.openPicked(listOf(Uri.EMPTY)) }) { reply = null }
        assertEquals(listOf<ChatItem?>(null), answered)
    }

    @Test fun aPictureGoesToTheChatOnScreenWhenItsOwnIsRemovedMeanwhile() {
        whileCopying({ input.openPicked(listOf(Uri.EMPTY)) }) {
            swipeOn()
            channels.value = listOf("third", "second")
        }
        assertEquals("second", opened.single().second)
    }

    /** A share or a photo from the camera app can start Chatter. */
    @Test fun aPictureThatStartsTheAppGoesToTheChatThatOpens() {
        val slow = CompletableDeferred<Picture>()
        copying += slow
        chat = null
        reply = null
        channels.value = emptyList()
        input.openPhoto(photo, taken = true)
        scope.runCurrent()
        channels.value = listOf("first", "second")
        chat = "second"
        reply = question
        slow.complete(Picture(photo, "image/jpeg"))
        scope.runCurrent()
        assertEquals("second", opened.single().second)
        assertEquals(question, answered.single())
    }
}
