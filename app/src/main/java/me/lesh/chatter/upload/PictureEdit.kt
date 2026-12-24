package me.lesh.chatter.upload

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What was changed on a picture. Everything is in pixels of the picture as opened in the editor,
 * upright and whole, so [marks] stay on what they cover when it is turned or cropped later.
 */
internal data class PictureEdit(
    /** In the order they were made; a later one covers an earlier one, but pixelated parts lie under all others. */
    val marks: List<Mark> = emptyList(),
    /** Null for the whole picture. */
    val crop: Rect? = null,
    /** Clockwise, 0 to 3. */
    val quarterTurns: Int = 0,
)

internal sealed interface Mark

internal data class Stroke(
    val points: List<Offset>,
    val width: Float,
    /** ARGB; null pixelates what the stroke covers. */
    val color: Int?,
) : Mark

internal data class TextMark(
    val id: Int,
    val text: String,
    val center: Offset,
    /** Height of the letters, as a text size. */
    val size: Float,
    /** Longer lines wrap here. */
    val maxWidth: Float,
    /** Clockwise, in degrees. */
    val rotation: Float,
    /** ARGB. */
    val color: Int,
) : Mark {
    /** Whether [point] is on the text, which takes up [box], or at most [slop] beside it. */
    fun contains(point: Offset, box: Size, slop: Float): Boolean {
        val angle = Math.toRadians(-rotation.toDouble())
        val away = point - center
        val x = away.x * cos(angle) - away.y * sin(angle)
        val y = away.x * sin(angle) + away.y * cos(angle)
        return abs(x) <= box.width / 2 + slop && abs(y) <= box.height / 2 + slop
    }
}

/** This size after [quarterTurns] clockwise. */
internal fun Size.turned(quarterTurns: Int): Size = if (quarterTurns % 2 == 0) this else Size(height, width)

/** Where this point of a picture of [size] is once the picture is turned. */
internal fun Offset.turned(quarterTurns: Int, size: Size): Offset = when (quarterTurns) {
    1 -> Offset(size.height - y, x)
    2 -> Offset(size.width - x, size.height - y)
    3 -> Offset(y, size.width - x)
    else -> this
}

/** The other way round: from the turned picture to the upright one of [size]. */
internal fun Offset.turnedBack(quarterTurns: Int, size: Size): Offset =
    turned((4 - quarterTurns) % 4, size.turned(quarterTurns))

internal fun Rect.turned(quarterTurns: Int, size: Size): Rect =
    spanning(topLeft.turned(quarterTurns, size), bottomRight.turned(quarterTurns, size))

internal fun Rect.turnedBack(quarterTurns: Int, size: Size): Rect =
    spanning(topLeft.turnedBack(quarterTurns, size), bottomRight.turnedBack(quarterTurns, size))

private fun spanning(a: Offset, b: Offset) = Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
