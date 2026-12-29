package me.lesh.chatter.ui.picture

import android.graphics.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.ui.PictureOutbox
import me.lesh.chatter.ui.PictureSender
import me.lesh.chatter.upload.AnimatedPictureException
import me.lesh.chatter.upload.MarkPainter
import me.lesh.chatter.upload.OpenPicture
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureDrawing
import me.lesh.chatter.upload.PictureEdit
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** An edited picture takes the original's place, and no copy is left behind or deleted too early. */
@OptIn(ExperimentalCoroutinesApi::class)
class PictureEditingTest {
    private val scope = TestScope()
    private val original = Picture(File("original"), "image/png")
    private val other = Picture(File("other"), "image/png")
    private val discarded = mutableListOf<Picture>()
    private val drawings = ArrayDeque<CompletableDeferred<Picture>>()
    private val opened = mutableListOf<Picture>()
    private var openFailure: Exception? = null

    private val sender = PictureSender(
        scope,
        object : PictureOutbox {
            override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit): UploadedPicture = awaitCancellation()
            override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) = Unit
            override val account: String? = "me"
            override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?) = SendResult.Ok
            override suspend fun report(result: SendResult) = Unit
            override fun discard(picture: Picture) { discarded += picture }
        },
        onSent = { },
    )
    private val editing = PictureEditing(
        scope,
        sender,
        object : PictureDrawing {
            override suspend fun open(picture: Picture): OpenPicture {
                openFailure?.let { throw it }
                opened += picture
                return object : OpenPicture {
                    override val size = Size(400f, 300f)
                    override fun drawOn(canvas: Canvas) = Unit
                    override fun marks(): MarkPainter = error("Nothing is drawn here")
                }
            }

            override suspend fun draw(original: Picture, open: OpenPicture, edit: PictureEdit) =
                CompletableDeferred<Picture>().also(drawings::addLast).await()

            override fun discard(picture: Picture) { discarded += picture }
        },
    )

    private fun openEditor(): PictureEditor {
        editing.open()
        scope.runCurrent()
        return editing.session!!.editor
    }

    private fun PictureEditor.drawLine() {
        startStroke(Offset.Zero, 5f, 1f)
        continueStroke(Offset(50f, 50f))
        endStroke()
    }

    private fun saveAs(name: String): Picture {
        val drawn = Picture(File(name), "image/png")
        editing.save()
        scope.runCurrent()
        drawings.removeFirst().complete(drawn)
        scope.runCurrent()
        return drawn
    }

    @Test fun theEditedPictureIsSentAndTheOriginalKeptUntilTheEnd() {
        sender.open(listOf(original, other), "forsen", null)
        openEditor().drawLine()
        val drawn = saveAs("drawn")
        assertNull(editing.session)
        assertEquals(listOf(drawn, other), sender.pictures.map { it.picture })
        assertTrue(discarded.isEmpty())
        sender.close()
        assertEquals(setOf(drawn, original, other), discarded.toSet())
    }

    @Test fun editingAgainStartsFromTheOriginalWithItsSteps() {
        sender.open(listOf(original), "forsen", null)
        openEditor().drawLine()
        val first = saveAs("first")
        val editor = openEditor()
        assertEquals(listOf(original, original), opened)
        assertTrue(editor.canUndo)
        editor.drawLine()
        val second = saveAs("second")
        assertEquals(second, sender.pictures.single().picture)
        assertEquals(listOf(first), discarded)
    }

    @Test fun everythingUndoneBringsTheOriginalBack() {
        sender.open(listOf(original), "forsen", null)
        openEditor().drawLine()
        val drawn = saveAs("drawn")
        openEditor().undo()
        editing.save()
        assertEquals(original, sender.pictures.single().picture)
        assertNull(sender.pictures.single().editedFrom)
        assertEquals(listOf(drawn), discarded)
    }

    @Test fun doneWithoutAChangeDrawsNothing() {
        sender.open(listOf(original), "forsen", null)
        openEditor()
        editing.save()
        scope.runCurrent()
        assertNull(editing.session)
        assertTrue(drawings.isEmpty())
    }

    @Test fun aPictureClosedWhileSavingLeavesNoFile() {
        sender.open(listOf(original), "forsen", null)
        openEditor().drawLine()
        editing.save()
        scope.runCurrent()
        sender.open(listOf(other), "forsen", null)
        assertNull(editing.session)
        val late = Picture(File("late"), "image/png")
        drawings.removeFirst().complete(late)
        scope.runCurrent()
        assertEquals(other, sender.pictures.single().picture)
        assertEquals(listOf(original, late), discarded)
        assertFalse(editing.isSaving)
    }

    @Test fun aSaveThatEndsLateLeavesTheNextPictureOpen() {
        sender.open(listOf(original), "forsen", null)
        openEditor().drawLine()
        editing.save()
        scope.runCurrent()
        sender.open(listOf(other), "forsen", null)
        val editor = openEditor()
        assertFalse(editing.isSaving)
        drawings.removeFirst().complete(Picture(File("late"), "image/png"))
        scope.runCurrent()
        assertEquals(editor, editing.session?.editor)
    }

    @Test fun aStrokeStillUnderTheFingerIsSaved() {
        sender.open(listOf(original), "forsen", null)
        openEditor().startStroke(Offset.Zero, 5f, 1f)
        assertTrue(editing.isUnsaved)
        saveAs("drawn")
        assertEquals(1, sender.pictures.single().editedFrom!!.steps.last().marks.size)
        assertFalse(editing.isUnsaved)
    }

    @Test fun aTextStillBeingTypedIsUnsaved() {
        sender.open(listOf(original), "forsen", null)
        val editor = openEditor()
        editor.pick(EditTool.Text)
        assertFalse(editing.isUnsaved)
        editor.typing = editor.typing!!.copy(value = TextFieldValue("hi"))
        assertTrue(editing.isUnsaved)
    }

    @Test fun aFailedSaveKeepsTheEditorOpen() {
        sender.open(listOf(original), "forsen", null)
        openEditor().drawLine()
        editing.save()
        scope.runCurrent()
        drawings.removeFirst().completeExceptionally(IOException("No room"))
        scope.runCurrent()
        assertNotNull(editing.session)
        assertFalse(editing.isSaving)
        assertEquals(R.string.picture_edit_not_saved, sender.notice?.text)
    }

    @Test fun anAnimatedPictureIsNotOpened() {
        openFailure = AnimatedPictureException()
        sender.open(listOf(original), "forsen", null)
        editing.open()
        scope.runCurrent()
        assertNull(editing.session)
        assertEquals(R.string.picture_edit_animated, sender.notice?.text)
    }
}
