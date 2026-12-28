package me.lesh.chatter.ui.picture

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.input.TextFieldValue
import me.lesh.chatter.upload.PictureEdit
import me.lesh.chatter.upload.Stroke
import me.lesh.chatter.upload.TextMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureEditorTest {
    private val editor = PictureEditor(Size(400f, 300f), listOf(PictureEdit()))
    private val place = TextPlace(center = Offset(200f, 150f), size = 30f, maxWidth = 300f)

    private fun draw(points: List<Offset>) {
        editor.startStroke(points.first(), width = 10f, gap = 2f)
        points.drop(1).forEach(editor::continueStroke)
        editor.endStroke()
    }

    private fun type(text: String) {
        editor.typing = editor.typing!!.copy(value = TextFieldValue(text))
        editor.finishTyping(place)
    }

    @Test fun undoTakesBackOneStrokeAtATime() {
        draw(listOf(Offset(0f, 0f), Offset(50f, 50f)))
        draw(listOf(Offset(10f, 0f), Offset(60f, 50f)))
        assertEquals(2, editor.edit.marks.size)
        editor.undo()
        assertEquals(listOf(Offset(0f, 0f), Offset(50f, 50f)), (editor.edit.marks.single() as Stroke).points)
        editor.undo()
        assertFalse(editor.canUndo)
        assertFalse(editor.isChanged)
    }

    @Test fun pointsTooCloseToTellApartAreLeftOut() {
        draw(listOf(Offset(0f, 0f), Offset(1f, 0f), Offset(3f, 0f)))
        assertEquals(listOf(Offset(0f, 0f), Offset(3f, 0f)), (editor.edit.marks.single() as Stroke).points)
    }

    @Test fun aStrokeThatTurnsIntoAZoomLeavesNothing() {
        editor.startStroke(Offset(5f, 5f), width = 10f, gap = 2f)
        editor.cancel()
        editor.continueStroke(Offset(50f, 50f))
        editor.endStroke()
        assertTrue(editor.edit.marks.isEmpty())
        assertFalse(editor.canUndo)
    }

    @Test fun onlyThePixelateToolDrawsWithoutAColor() {
        draw(listOf(Offset(0f, 0f)))
        editor.pick(EditTool.Pixelate)
        draw(listOf(Offset(9f, 9f)))
        val (line, hidden) = editor.edit.marks.map { it as Stroke }
        assertEquals(editor.color.toArgb(), line.color)
        assertNull(hidden.color)
    }

    @Test fun aCropStaysOnTheSamePartWhenThePictureIsTurned() {
        editor.dragCrop(CropHandle.TopLeft, Offset(100f, 50f), min = 20f)
        editor.keep()
        assertEquals(Rect(100f, 50f, 400f, 300f), editor.edit.crop)
        editor.turn()
        assertEquals(Rect(100f, 50f, 400f, 300f), editor.edit.crop)
        // Turned clockwise, the picture's left edge is on top.
        editor.dragCrop(CropHandle.Top, Offset(0f, 30f), min = 20f)
        assertEquals(Rect(130f, 50f, 400f, 300f), editor.edit.crop)
    }

    @Test fun aCropDraggedBackToTheWholePictureIsNone() {
        editor.dragCrop(CropHandle.Right, Offset(-100f, 0f), min = 20f)
        editor.keep()
        editor.dragCrop(CropHandle.Right, Offset(500f, 0f), min = 20f)
        assertNull(editor.edit.crop)
    }

    @Test fun fourTurnsAreNoChange() {
        repeat(4) { editor.turn() }
        assertFalse(editor.isChanged)
    }

    @Test fun textToolStartsTypingOnlyWhileThereIsNoText() {
        editor.pick(EditTool.Text)
        type(" hi ")
        assertEquals("hi", editor.selectedText?.text)
        editor.pick(EditTool.Draw)
        editor.pick(EditTool.Text)
        assertNull(editor.typing)
    }

    @Test fun textTypedOnATurnedPictureIsUpright() {
        editor.turn()
        editor.pick(EditTool.Text)
        type("hi")
        assertEquals(-90f, editor.selectedText?.rotation)
    }

    @Test fun anEmptiedTextIsGoneAndUndoBringsItBack() {
        editor.pick(EditTool.Text)
        type("hi")
        editor.typeSelected()
        type("  ")
        assertTrue(editor.edit.marks.isEmpty())
        editor.undo()
        assertEquals("hi", (editor.edit.marks.single() as TextMark).text)
    }

    @Test fun nothingTypedIsNoStep() {
        editor.pick(EditTool.Text)
        type("")
        assertFalse(editor.canUndo)
    }

    @Test fun textsOfAnEarlierVisitKeepTheirOwnIds() {
        editor.pick(EditTool.Text)
        type("first")
        val again = PictureEditor(editor.size, editor.steps)
        again.typeNew()
        again.typing = again.typing!!.copy(value = TextFieldValue("second"))
        again.finishTyping(place)
        assertEquals(2, again.edit.marks.map { (it as TextMark).id }.toSet().size)
    }

    @Test fun aColorGoesToTheSelectedText() {
        editor.pick(EditTool.Text)
        type("hi")
        editor.pickColor(1f)
        editor.keep()
        assertEquals(Color.Black.toArgb(), editor.selectedText?.color)
    }

    @Test fun aTextTypedAnewKeepsItsColorUntilAnotherIsPicked() {
        editor.pick(EditTool.Text)
        type("hi")
        val red = editor.selectedText!!.color
        editor.selectText(null)
        editor.pickColor(1f)
        editor.selectText((editor.edit.marks.single() as TextMark).id)
        editor.typeSelected()
        type("hello")
        assertEquals(red, editor.selectedText?.color)
        editor.typeSelected()
        editor.pickColor(0f)
        type("hello")
        assertEquals(Color.White.toArgb(), editor.selectedText?.color)
    }

    @Test fun aTextCannotLeaveThePicture() {
        editor.pick(EditTool.Text)
        type("hi")
        editor.moveText(editor.selectedText!!.id, Offset(-900f, 900f), zoom = 1f, degrees = 0f)
        assertEquals(Offset(0f, 300f), editor.selectedText?.center)
    }

    @Test fun aTurnedTextIsHitWhereItIsSeen() {
        editor.pick(EditTool.Text)
        type("hi")
        editor.moveText(editor.selectedText!!.id, Offset.Zero, zoom = 1f, degrees = 90f)
        val wide = { _: TextMark -> Size(100f, 20f) }
        assertEquals("hi", editor.textAt(Offset(200f, 190f), 0f, wide)?.text)
        assertNull(editor.textAt(Offset(240f, 150f), 0f, wide))
    }

    @Test fun cropCornersWinOverEdgesAndTheInside() {
        val frame = Rect(100f, 100f, 300f, 300f)
        assertEquals(CropHandle.TopLeft, cropHandleAt(Offset(110f, 90f), frame, reach = 30f))
        assertEquals(CropHandle.Right, cropHandleAt(Offset(310f, 200f), frame, reach = 30f))
        assertEquals(CropHandle.Inside, cropHandleAt(Offset(200f, 200f), frame, reach = 30f))
        assertNull(cropHandleAt(Offset(400f, 200f), frame, reach = 30f))
    }

    @Test fun aNarrowCropFrameMovesByItsMiddle() {
        val frame = Rect(100f, 100f, 148f, 250f)
        assertEquals(CropHandle.Inside, cropHandleAt(Offset(124f, 175f), frame, reach = 32f))
        assertEquals(CropHandle.Left, cropHandleAt(Offset(108f, 175f), frame, reach = 32f))
        assertEquals(CropHandle.Left, cropHandleAt(Offset(70f, 175f), frame, reach = 32f))
    }

    @Test fun aSmallTextKeepsItsSizeWhenMoved() {
        editor.pick(EditTool.Text)
        editor.typing = editor.typing!!.copy(value = TextFieldValue("hi"))
        editor.finishTyping(TextPlace(Offset(200f, 150f), 1f, 100f))
        val text = editor.selectedText!!
        editor.moveText(text.id, Offset(10f, 0f), zoom = 1f, degrees = 0f)
        assertEquals(text.size, editor.selectedText!!.size)
        editor.moveText(text.id, Offset.Zero, zoom = 0.5f, degrees = 0f)
        assertEquals(text.size, editor.selectedText!!.size)
    }

    @Test fun theCropFrameStaysInsideThePictureAndLargeEnough() {
        val whole = Size(400f, 300f)
        val frame = Rect(100f, 100f, 200f, 200f)
        assertEquals(Rect(0f, 0f, 100f, 100f), frame.dragged(CropHandle.Inside, Offset(-500f, -500f), whole, min = 40f))
        assertEquals(Rect(160f, 100f, 200f, 200f), frame.dragged(CropHandle.Left, Offset(500f, 0f), whole, min = 40f))
    }
}
