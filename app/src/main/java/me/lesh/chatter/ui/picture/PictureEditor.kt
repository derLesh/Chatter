package me.lesh.chatter.ui.picture

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.lesh.chatter.upload.Mark
import me.lesh.chatter.upload.PictureEdit
import me.lesh.chatter.upload.Stroke
import me.lesh.chatter.upload.TextMark
import me.lesh.chatter.upload.turned
import me.lesh.chatter.upload.turnedBack
import kotlin.math.abs

internal enum class EditTool { Crop, Draw, Pixelate, Text }

/** As wide as it looks on the screen: zoomed in, the same brush draws a finer line on the picture. */
internal enum class BrushSize(val width: Dp) { Thin(4.dp), Medium(12.dp), Thick(28.dp) }

/** What is being typed; [id] is the text it changes, null for a new one. */
internal data class TextDraft(val id: Int?, val value: TextFieldValue, val color: Color)

/** Where a new text goes, in the picture's pixels. */
internal class TextPlace(val center: Offset, val size: Float, val maxWidth: Float)

/**
 * The state of the editor for a picture of [size]: the tool in hand and what was done so far, one
 * entry in [steps] for each thing Undo takes back. A finger on its way changes [edit] alone, and
 * lifting it makes that the next step.
 */
@Stable
internal class PictureEditor(val size: Size, steps: List<PictureEdit>) {
    private val before = steps.last()

    var steps by mutableStateOf(steps)
        private set

    /** What the picture looks like right now. */
    var edit by mutableStateOf(steps.last())
        private set

    var tool by mutableStateOf(EditTool.Draw)
        private set
    var brush by mutableStateOf(BrushSize.Medium)
    var pixelBrush by mutableStateOf(BrushSize.Thick)

    /** Where the color was picked on the slider, 0 at its top to 1. */
    var colorAt by mutableFloatStateOf(START_COLOR)
        private set
    val color: Color get() = sliderColor(colorAt)

    private var selectedId by mutableStateOf<Int?>(null)

    /** The text that buttons and two fingers change. */
    val selectedText: TextMark? get() = edit.marks.firstNotNullOfOrNull { mark -> (mark as? TextMark)?.takeIf { it.id == selectedId } }

    var typing by mutableStateOf<TextDraft?>(null)

    val canUndo: Boolean get() = steps.size > 1
    val isChanged: Boolean get() = edit != before
    val isTyping: Boolean get() = typing?.value?.text?.isNotBlank() == true

    private var strokeGap = 0f
    private var drawing = false
    private var nextTextId = steps.flatMap { it.marks }.maxOfOrNull { (it as? TextMark)?.id ?: 0 }?.plus(1) ?: 1

    fun pick(tool: EditTool) {
        this.tool = tool
        selectedId = null
        if (tool == EditTool.Text && edit.marks.none { it is TextMark }) typeNew()
    }

    fun undo() {
        if (!canUndo) return
        drawing = false
        steps = steps.dropLast(1)
        edit = steps.last()
    }

    /** Makes what a finger or a button changed the next step. */
    fun keep() {
        if (edit != steps.last()) steps = steps + edit
    }

    /** Points closer together than [gap] are left out: the line looks the same without them. */
    fun startStroke(at: Offset, width: Float, gap: Float) {
        drawing = true
        strokeGap = gap
        val color = if (tool == EditTool.Pixelate) null else color.toArgb()
        edit = edit.copy(marks = edit.marks + Stroke(listOf(at), width, color))
    }

    fun continueStroke(to: Offset) {
        val stroke = edit.marks.lastOrNull() as? Stroke ?: return
        if (!drawing || (to - stroke.points.last()).getDistance() < strokeGap) return
        edit = edit.copy(marks = edit.marks.dropLast(1) + stroke.copy(points = stroke.points + to))
    }

    fun endStroke() {
        if (drawing) keep()
        drawing = false
    }

    /** Takes back a stroke or drag still under the finger. */
    fun cancel() {
        drawing = false
        edit = steps.last()
    }

    fun turn() {
        edit = edit.copy(quarterTurns = (edit.quarterTurns + 1) % 4)
        keep()
    }

    fun resetCrop() {
        edit = edit.copy(crop = null)
        keep()
    }

    /**
     * Moves [handle] of the crop frame [by] from where the last step left it, in pixels of the picture
     * as it is turned now. The frame stays inside the picture and at least [min] on each side.
     */
    fun dragCrop(handle: CropHandle, by: Offset, min: Float) {
        val turns = edit.quarterTurns
        val whole = size.turned(turns)
        val from = steps.last().crop?.turned(turns, size) ?: whole.toRect()
        val dragged = from.dragged(handle, by, whole, min)
        edit = edit.copy(crop = if (dragged == whole.toRect()) null else dragged.turnedBack(turns, size))
    }

    /** The topmost text at [point], as [sizeOf] measures them, or at most [slop] beside it. */
    fun textAt(point: Offset, slop: Float, sizeOf: (TextMark) -> Size): TextMark? =
        edit.marks.filterIsInstance<TextMark>().lastOrNull { it.contains(point, sizeOf(it), slop) }

    fun selectText(id: Int?) {
        selectedId = id
    }

    fun typeNew() {
        typing = TextDraft(null, TextFieldValue(""), color)
    }

    fun typeSelected() {
        typing = selectedText?.let { TextDraft(it.id, TextFieldValue(it.text, TextRange(it.text.length)), Color(it.color)) }
    }

    /** Puts what was typed on the picture, a new text at [place]. An emptied text goes away. */
    fun finishTyping(place: TextPlace) {
        val draft = typing ?: return
        typing = null
        val text = draft.value.text.trim()
        if (draft.id != null) {
            if (text.isEmpty()) deleteText(draft.id) else changeText(draft.id) { it.copy(text = text, color = draft.color.toArgb()) }
        } else if (text.isNotEmpty()) {
            val id = nextTextId++
            // Upright as the picture is seen now.
            val mark = TextMark(id, text, place.center, place.size, place.maxWidth, -90f * edit.quarterTurns, draft.color.toArgb())
            edit = edit.copy(marks = edit.marks + mark)
            selectedId = id
        }
        keep()
    }

    /** Moves the text [by] on the picture, and makes it [zoom] times as large and turns it by [degrees]. */
    fun moveText(id: Int, by: Offset, zoom: Float, degrees: Float) = changeText(id) {
        // Typed zoomed in it can be smaller than that, and then only grows by zooming.
        val smallest = minOf(it.size, size.maxDimension * SMALLEST_TEXT)
        val textSize = (it.size * zoom).coerceIn(smallest, maxOf(it.size, size.maxDimension * LARGEST_TEXT))
        it.copy(
            // Kept on the picture, where a finger can get hold of it again.
            center = Offset((it.center.x + by.x).coerceIn(0f, size.width), (it.center.y + by.y).coerceIn(0f, size.height)),
            size = textSize,
            maxWidth = it.maxWidth * textSize / it.size,
            rotation = it.rotation + degrees,
        )
    }

    fun deleteSelectedText() {
        selectedId?.let(::deleteText)
        keep()
    }

    /** Colors what comes next, and the text being typed or selected; [keep] ends the slide over the colors. */
    fun pickColor(at: Float) {
        colorAt = at.coerceIn(0f, 1f)
        val draft = typing
        if (draft != null) {
            typing = draft.copy(color = color)
        } else if (tool == EditTool.Text) {
            selectedId?.let { id -> changeText(id) { it.copy(color = color.toArgb()) } }
        }
    }

    private fun changeText(id: Int, change: (TextMark) -> TextMark) {
        edit = edit.copy(marks = edit.marks.map { if (it is TextMark && it.id == id) change(it) else it })
    }

    private fun deleteText(id: Int) {
        edit = edit.copy(marks = edit.marks.filterNot { mark: Mark -> mark is TextMark && mark.id == id })
    }

    private companion object {
        /** Red, the second of the slider's colors. */
        const val START_COLOR = 1f / 9

        /** Text sizes, as shares of the picture's longer side. */
        const val SMALLEST_TEXT = 0.01f
        const val LARGEST_TEXT = 0.5f
    }
}

/** From top to bottom; the ends are white and black, for a finger that slides past them. */
internal val SLIDER_COLORS = listOf(
    Color(0xFFFFFFFF), Color(0xFFFF3B30), Color(0xFFFF9500), Color(0xFFFFCC00), Color(0xFF34C759),
    Color(0xFF00C7E6), Color(0xFF007AFF), Color(0xFFAF52DE), Color(0xFFFF2D78), Color(0xFF000000),
)

/** The color at [position] of the slider, mixed the way a gradient draws it. */
internal fun sliderColor(position: Float): Color {
    val at = position.coerceIn(0f, 1f) * SLIDER_COLORS.lastIndex
    val index = at.toInt().coerceAtMost(SLIDER_COLORS.lastIndex - 1)
    val (from, to) = SLIDER_COLORS[index] to SLIDER_COLORS[index + 1]
    val share = at - index
    return Color(
        red = from.red + (to.red - from.red) * share,
        green = from.green + (to.green - from.green) * share,
        blue = from.blue + (to.blue - from.blue) * share,
    )
}

/** What a finger got hold of on the crop frame; [Inside] moves it as a whole. */
internal enum class CropHandle(val left: Boolean = false, val top: Boolean = false, val right: Boolean = false, val bottom: Boolean = false) {
    TopLeft(left = true, top = true),
    TopRight(right = true, top = true),
    BottomLeft(left = true, bottom = true),
    BottomRight(right = true, bottom = true),
    Left(left = true),
    Top(top = true),
    Right(right = true),
    Bottom(bottom = true),
    Inside,
    ;

    /** Where it is on [frame]. */
    fun on(frame: Rect) = Offset(
        if (left) frame.left else if (right) frame.right else frame.center.x,
        if (top) frame.top else if (bottom) frame.bottom else frame.center.y,
    )
}

/** This crop frame with [handle] moved [by], inside a picture of [whole] and at least [min] on each side. */
internal fun Rect.dragged(handle: CropHandle, by: Offset, whole: Size, min: Float): Rect {
    if (handle == CropHandle.Inside) {
        return translate(by.x.coerceIn(-left, whole.width - right), by.y.coerceIn(-top, whole.height - bottom))
    }
    // A picture or crop smaller than that already may stay so.
    val minWidth = minOf(min, width)
    val minHeight = minOf(min, height)
    return Rect(
        left = if (handle.left) (left + by.x).coerceIn(0f, right - minWidth) else left,
        top = if (handle.top) (top + by.y).coerceIn(0f, bottom - minHeight) else top,
        right = if (handle.right) (right + by.x).coerceIn(left + minWidth, whole.width) else right,
        bottom = if (handle.bottom) (bottom + by.y).coerceIn(top + minHeight, whole.height) else bottom,
    )
}

/**
 * The handle within [reach] of [point], corners before edges. Inside a narrow [frame] the edges
 * reach less far, so its middle still moves it.
 */
internal fun cropHandleAt(point: Offset, frame: Rect, reach: Float): CropHandle? {
    CropHandle.entries.take(CORNERS).firstOrNull { (it.on(frame) - point).getDistance() <= reach }?.let { return it }
    val alongX = point.x in frame.left..frame.right
    val alongY = point.y in frame.top..frame.bottom
    val inside = alongX && alongY
    fun near(a: Float, b: Float, extent: Float) = abs(a - b) <= if (inside) minOf(reach, extent / 4) else reach
    return when {
        alongY && near(point.x, frame.left, frame.width) -> CropHandle.Left
        alongY && near(point.x, frame.right, frame.width) -> CropHandle.Right
        alongX && near(point.y, frame.top, frame.height) -> CropHandle.Top
        alongX && near(point.y, frame.bottom, frame.height) -> CropHandle.Bottom
        inside -> CropHandle.Inside
        else -> null
    }
}

private const val CORNERS = 4
