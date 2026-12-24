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
import me.lesh.chatter.upload.turned
import me.lesh.chatter.upload.turnedBack
import kotlin.math.max
import kotlin.math.min

/**
 * How the editor lays a picture of [picture] pixels onto the screen: turned, only its [crop], as
 * large as fits into [viewport], then [zoom] times that and moved by [pan].
 */
internal class PictureView(
    private val picture: Size,
    private val quarterTurns: Int,
    crop: Rect?,
    private val viewport: Rect,
    zoom: Float = 1f,
    pan: Offset = Offset.Zero,
) {
    private val shown = crop?.turned(quarterTurns, picture) ?: picture.turned(quarterTurns).toRect()

    /** Screen pixels for one of the picture's. */
    val scale = min(viewport.width / shown.width, viewport.height / shown.height).coerceAtLeast(SMALLEST_SCALE) * zoom

    /** Where the top left corner of the whole turned picture lands. */
    val origin = viewport.center + pan - shown.center * scale

    /** The shown part on the screen. */
    val frame = onScreen(shown)

    fun toScreen(point: Offset): Offset = origin + point.turned(quarterTurns, picture) * scale

    fun toPicture(point: Offset): Offset = ((point - origin) / scale).turnedBack(quarterTurns, picture)

    /** How far a finger that moved [by] on the screen moved on the picture. */
    fun movedOnPicture(by: Offset): Offset = toPicture(by) - toPicture(Offset.Zero)

    /** A part of the turned picture, on the screen. */
    fun onScreen(part: Rect) = Rect(origin + part.topLeft * scale, origin + part.bottomRight * scale)

    /** The middle of what can be seen of the picture. */
    fun middle(): Offset {
        val seen = if (frame.overlaps(viewport)) frame.intersect(viewport) else frame
        return toPicture(seen.center)
    }

    private companion object {
        /** Before the screen is measured there is no room at all, and nothing may be divided by zero. */
        const val SMALLEST_SCALE = 0.0001f
    }
}

/** How far two fingers have zoomed into the picture. */
@Stable
internal class EditorZoom {
    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set

    fun reset() {
        zoom = 1f
        pan = Offset.Zero
    }

    /**
     * Zooms by [factor] around [focus] and moves [by]. [fitted] is the picture's size when not
     * zoomed; zoomed in, its edges can be pulled [spare] into the [viewport], out from under the slider.
     */
    fun change(factor: Float, focus: Offset, by: Offset, fitted: Size, viewport: Rect, spare: Float) {
        val next = (zoom * factor).coerceIn(1f, LARGEST_ZOOM)
        val fromCenter = focus - viewport.center
        val moved = fromCenter - (fromCenter - pan) * (next / zoom) + by
        fun limit(picture: Float, room: Float) = if (next > 1f) max(0f, (picture * next - room) / 2) + spare else 0f
        val maxX = limit(fitted.width, viewport.width)
        val maxY = limit(fitted.height, viewport.height)
        pan = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
        zoom = next
    }

    private companion object {
        const val LARGEST_ZOOM = 10f
    }
}
