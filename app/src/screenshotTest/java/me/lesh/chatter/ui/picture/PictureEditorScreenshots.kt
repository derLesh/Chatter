package me.lesh.chatter.ui.picture

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.graphics.createBitmap
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.upload.DecodedPicture
import me.lesh.chatter.upload.PictureEdit

/** A made-up screenshot with lines of text, to see what the brushes leave of them. */
private fun page() = createBitmap(1080, 1400).also { page ->
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(page).apply {
        drawColor(android.graphics.Color.rgb(235, 240, 250))
        paint.textSize = 48f
        repeat(16) { drawText("Line $it: some words to read", 60f, 100f + it * 80, paint) }
    }
}

@Composable
private fun Editor(dark: Boolean, change: PictureEditor.() -> Unit) = ChatterTheme(if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
    val open = remember { DecodedPicture(page()) }
    val editor = remember { PictureEditor(open.size, listOf(PictureEdit())).apply(change) }
    PictureEditorScreen(editor, open, saving = false, onDone = {}, onDiscard = {})
}

private fun PictureEditor.line(width: Float, points: List<Offset>) {
    startStroke(points.first(), width, 1f)
    points.drop(1).forEach(::continueStroke)
    endStroke()
}

private fun PictureEditor.write(text: String) {
    pick(EditTool.Text)
    typeNew()
    typing = typing!!.copy(value = TextFieldValue(text))
    finishTyping(TextPlace(Offset(540f, 1000f), 110f, 900f))
}

@PreviewTest @Preview(widthDp = 411, heightDp = 860)
@Composable fun PictureEditorDrawn() = Editor(dark = true) {
    line(30f, listOf(Offset(100f, 300f), Offset(400f, 500f), Offset(700f, 250f), Offset(1000f, 600f)))
    pick(EditTool.Pixelate)
    line(90f, listOf(Offset(60f, 800f), Offset(700f, 800f)))
    write("look at this")
}

@PreviewTest @Preview(widthDp = 360, heightDp = 700, locale = "de")
@Composable fun PictureEditorPixelateGerman() = Editor(dark = false) {
    pick(EditTool.Pixelate)
    line(90f, listOf(Offset(60f, 800f), Offset(700f, 800f)))
}

@PreviewTest @Preview(widthDp = 360, heightDp = 700, locale = "de")
@Composable fun PictureEditorCropTurnedGerman() = Editor(dark = false) {
    pick(EditTool.Crop)
    dragCrop(CropHandle.TopLeft, Offset(200f, 300f), 50f)
    keep()
    turn()
}

@PreviewTest @Preview(widthDp = 860, heightDp = 411)
@Composable fun PictureEditorCroppedLandscape() = Editor(dark = true) {
    dragCrop(CropHandle.Bottom, Offset(0f, -900f), 50f)
    keep()
    check(edit.crop == Rect(0f, 0f, 1080f, 500f))
}

/** Half a phone on its side: too narrow for the options beside the tools. */
@PreviewTest @Preview(widthDp = 400, heightDp = 360, locale = "de", fontScale = 1.5f)
@Composable fun PictureEditorSplitScreenGerman() = Editor(dark = true) { write("hallo") }
