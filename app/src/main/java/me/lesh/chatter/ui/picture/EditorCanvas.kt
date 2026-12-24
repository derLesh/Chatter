package me.lesh.chatter.ui.picture

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withSave
import me.lesh.chatter.upload.MarkPainter
import me.lesh.chatter.upload.OpenPicture
import me.lesh.chatter.upload.TextMark
import me.lesh.chatter.upload.turn

/** The picture with its marks, and what fingers do to it; [onTouch] tells when one starts and stops drawing. */
@Composable
internal fun EditorCanvas(
    editor: PictureEditor,
    open: OpenPicture,
    painter: MarkPainter,
    zoom: EditorZoom,
    view: PictureView,
    viewport: Rect,
    enabled: Boolean,
    onTouch: (Boolean) -> Unit,
) {
    // Read anew on every event: zooming changes them under the fingers.
    val currentView by rememberUpdatedState(view)
    val currentViewport by rememberUpdatedState(viewport)
    val tool = editor.tool
    val gestures = if (!enabled) {
        Modifier
    } else {
        Modifier.pointerInput(editor, tool) {
            val zoomBy = { event: PointerEvent ->
                val fitted = currentView.frame.size / zoom.zoom
                zoom.change(event.calculateZoom(), event.calculateCentroid(), event.calculatePan(), fitted, currentViewport, SPARE.toPx())
            }
            when (tool) {
                EditTool.Crop -> cropGestures(editor, { currentView })
                EditTool.Draw, EditTool.Pixelate -> drawGestures(editor, { currentView }, onTouch, zoomBy)
                EditTool.Text -> textGestures(editor, painter, zoom, { currentView }, onTouch, zoomBy)
            }
        }
    }
    // A line drawn in from the edge is not the back gesture.
    val drawing = tool == EditTool.Draw || tool == EditTool.Pixelate
    Canvas(Modifier.fillMaxSize().then(if (drawing) Modifier.systemGestureExclusion() else Modifier).then(gestures)) {
        val edit = editor.edit
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.withSave {
                view.frame.let { clipRect(it.left, it.top, it.right, it.bottom) }
                translate(view.origin.x, view.origin.y)
                scale(view.scale, view.scale)
                turn(edit.quarterTurns, editor.size)
                open.drawOn(this)
                painter.draw(this, edit.marks)
            }
        }
        if (tool == EditTool.Crop) {
            drawCropFrame(cropFrame(editor, view))
        } else if (tool == EditTool.Text && editor.typing == null) {
            editor.selectedText?.let { drawTextOutline(it, painter.sizeOf(it), view, edit.quarterTurns) }
        }
    }
}

/** The crop on the screen, the whole picture while there is none. */
private fun cropFrame(editor: PictureEditor, view: PictureView): Rect =
    editor.edit.crop?.let { Rect(view.toScreen(it.topLeft), view.toScreen(it.bottomRight)) }?.let {
        // Turned, the corners change places.
        Rect(minOf(it.left, it.right), minOf(it.top, it.bottom), maxOf(it.left, it.right), maxOf(it.top, it.bottom))
    } ?: view.frame

private suspend fun PointerInputScope.cropGestures(editor: PictureEditor, view: () -> PictureView) = awaitEachGesture {
    val down = awaitFirstDown()
    val handle = cropHandleAt(down.position, cropFrame(editor, view()), HANDLE_REACH.toPx()) ?: return@awaitEachGesture
    try {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            val scale = view().scale
            editor.dragCrop(handle, (change.position - down.position) / scale, SMALLEST_CROP.toPx() / scale)
            change.consume()
            if (!change.pressed) break
        }
    } finally {
        editor.keep()
    }
}

private suspend fun PointerInputScope.drawGestures(
    editor: PictureEditor,
    view: () -> PictureView,
    onTouch: (Boolean) -> Unit,
    zoomBy: (PointerEvent) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown()
    val brush = if (editor.tool == EditTool.Pixelate) editor.pixelBrush else editor.brush
    editor.startStroke(view().toPicture(down.position), brush.width.toPx() / view().scale, STROKE_GAP.toPx() / view().scale)
    var zooming = false
    var farthest = 0f
    try {
        do {
            val event = awaitPointerEvent()
            val fingers = event.changes.count { it.pressed }
            // Two fingers hardly ever come down at once: the line the first one began was not meant.
            // A long one was, and the second finger is the hand holding the phone.
            if (!zooming && fingers > 1 && farthest < ZOOM_INSTEAD.toPx()) {
                editor.cancel()
                zooming = true
                onTouch(false)
            }
            if (zooming) {
                if (fingers > 1) zoomBy(event)
            } else {
                event.changes.firstOrNull { it.id == down.id }?.let { change ->
                    farthest = maxOf(farthest, (change.position - down.position).getDistance())
                    if (farthest > viewConfiguration.touchSlop) onTouch(true)
                    change.historical.forEach { editor.continueStroke(view().toPicture(it.position)) }
                    editor.continueStroke(view().toPicture(change.position))
                }
            }
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    } finally {
        editor.endStroke()
        onTouch(false)
    }
}

/**
 * A finger moves the text it is on, and two resize and turn the selected one wherever they are: a
 * small text has no room for both. Without a text selected they zoom. A tap selects, and on the
 * selected text it opens the keyboard.
 */
private suspend fun PointerInputScope.textGestures(
    editor: PictureEditor,
    painter: MarkPainter,
    zoom: EditorZoom,
    view: () -> PictureView,
    onTouch: (Boolean) -> Unit,
    zoomBy: (PointerEvent) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown()
    val selected = editor.selectedText?.id
    val hit = editor.textAt(view().toPicture(down.position), TEXT_REACH.toPx() / view().scale, painter::sizeOf)?.id
    var moved = Offset.Zero
    var dragging = false
    try {
        do {
            val event = awaitPointerEvent()
            val fingers = event.changes.count { it.pressed }
            moved += event.calculatePan()
            if (!dragging && (fingers > 1 || moved.getDistance() > viewConfiguration.touchSlop)) {
                dragging = true
                hit?.let(editor::selectText)
            }
            if (dragging) {
                val text = hit ?: selected.takeIf { fingers > 1 }
                if (text != null) {
                    onTouch(true)
                    editor.moveText(text, view().movedOnPicture(event.calculatePan()), event.calculateZoom(), event.calculateRotation())
                } else if (fingers > 1 || zoom.zoom > 1f) {
                    zoomBy(event)
                }
            }
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        if (!dragging) {
            if (hit != null && hit == selected) editor.typeSelected() else editor.selectText(hit)
        }
    } finally {
        editor.keep()
        onTouch(false)
    }
}

private fun DrawScope.drawCropFrame(frame: Rect) {
    clipRect(frame.left, frame.top, frame.right, frame.bottom, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.6f)) }
    val thin = 1.dp.toPx()
    for (third in 1..2) {
        val x = frame.left + frame.width * third / 3
        val y = frame.top + frame.height * third / 3
        drawLine(Color.White.copy(alpha = 0.4f), Offset(x, frame.top), Offset(x, frame.bottom), thin)
        drawLine(Color.White.copy(alpha = 0.4f), Offset(frame.left, y), Offset(frame.right, y), thin)
    }
    drawRect(Color.White, frame.topLeft, frame.size, style = Stroke(thin * 1.5f))
    val thick = 4.dp.toPx()
    val length = 20.dp.toPx().coerceAtMost(frame.minDimension / 3)
    CropHandle.entries.filter { it != CropHandle.Inside }.forEach { handle ->
        val at = handle.on(frame)
        val alongX = if (handle.left) 1f else if (handle.right) -1f else 0f
        val alongY = if (handle.top) 1f else if (handle.bottom) -1f else 0f
        if (alongX != 0f && alongY != 0f) {
            drawLine(Color.White, at, at + Offset(length * alongX, 0f), thick, StrokeCap.Round)
            drawLine(Color.White, at, at + Offset(0f, length * alongY), thick, StrokeCap.Round)
        } else {
            val along = if (alongX != 0f) Offset(0f, length / 2) else Offset(length / 2, 0f)
            drawLine(Color.White, at - along, at + along, thick, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawTextOutline(text: TextMark, size: Size, view: PictureView, quarterTurns: Int) {
    val center = view.toScreen(text.center)
    val room = 8.dp.toPx()
    val box = Size(size.width * view.scale + 2 * room, size.height * view.scale + 2 * room)
    rotate(text.rotation + 90f * quarterTurns, center) {
        val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        val corner = CornerRadius(8.dp.toPx())
        val topLeft = center - Offset(box.width / 2, box.height / 2)
        // Dark under the light dashes, so one of the two shows on any picture.
        drawRoundRect(Color.Black.copy(alpha = 0.5f), topLeft, box, corner, style = Stroke(2.dp.toPx()))
        drawRoundRect(Color.White, topLeft, box, corner, style = Stroke(1.5.dp.toPx(), pathEffect = dashes))
    }
}

/** How far beside a crop handle a finger still gets it. */
private val HANDLE_REACH = 32.dp
private val SMALLEST_CROP = 48.dp
private val TEXT_REACH = 12.dp

/** Points of a stroke closer than this make no difference on the screen. */
private val STROKE_GAP = 1.5.dp

/** A stroke shorter than this when a second finger comes down was the start of a zoom. */
private val ZOOM_INSTEAD = 24.dp

/** How far a zoomed picture's edges can be pulled in, out from under the slider. */
private val SPARE = 64.dp
