package me.lesh.chatter.upload

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.withTranslation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.lesh.chatter.net.PictureMemory
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Drawn on, a GIF or an animated WebP would come out as a still picture. */
class AnimatedPictureException : IOException("The picture is animated")

/** Opens pictures for the editor and draws what was made of them into a file of its own. */
internal interface PictureDrawing {
    suspend fun open(picture: Picture): OpenPicture

    /** [original] with the [edit] made on it as [open]. */
    suspend fun draw(original: Picture, open: OpenPicture, edit: PictureEdit): Picture

    fun discard(picture: Picture)
}

/** A picture in the editor, small enough to draw on every frame. */
internal interface OpenPicture {
    val size: Size

    fun drawOn(canvas: Canvas)

    /** One per place that draws: it keeps what it has worked out and belongs to one thread. */
    fun marks(): MarkPainter
}

internal class PictureRenderer(private val files: ImageUploader, private val memory: PictureMemory) : PictureDrawing {
    override suspend fun open(picture: Picture): OpenPicture = withContext(Dispatchers.IO) {
        DecodedPicture(decode(picture.file, OPEN_SIDE))
    }

    /**
     * Drawn from the pixels alone, so nothing of what the original file carried beside them is left:
     * no place or time, and no brightness map (Ultra HDR) that still shows what was pixelated.
     */
    override suspend fun draw(original: Picture, open: OpenPicture, edit: PictureEdit): Picture {
        // Cancelled in the middle of drawing, the file is written all the same, and nobody gets it.
        var unclaimed: Picture? = null
        try {
            return withContext(Dispatchers.IO) { drawNow(original, open, edit).also { unclaimed = it } }.also { unclaimed = null }
        } finally {
            unclaimed?.let(files::discard)
        }
    }

    private fun drawNow(original: Picture, open: OpenPicture, edit: PictureEdit): Picture {
        val full = decode(original.file, DRAWN_SIDE)
        val size = open.size
        val shown = edit.crop?.turned(edit.quarterTurns, size) ?: size.turned(edit.quarterTurns).toRect()
        // Each side on its own: rounded, a very narrow picture is not equally larger in both.
        val scale = Size(full.width / size.width, full.height / size.height).turned(edit.quarterTurns)
        val drawn = createBitmap(
            (shown.width * scale.width).roundToInt().coerceAtLeast(1),
            (shown.height * scale.height).roundToInt().coerceAtLeast(1),
        )
        val canvas = Canvas(drawn)
        canvas.scale(drawn.width / shown.width, drawn.height / shown.height)
        canvas.translate(-shown.left, -shown.top)
        canvas.turn(edit.quarterTurns, size)
        canvas.drawBitmap(full, null, RectF(0f, 0f, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
        open.marks().draw(canvas, edit.marks)
        // A screenshot stays as sharp as it was, and see-through parts stay see-through.
        val lossless = original.type == "image/png" || full.hasAlpha()
        full.recycle()
        try {
            return store(drawn, lossless)
        } finally {
            drawn.recycle()
        }
    }

    override fun discard(picture: Picture) = files.discard(picture)

    private fun store(drawn: Bitmap, lossless: Boolean): Picture {
        if (lossless) {
            val png = files.store("image/png") { drawn.write(Bitmap.CompressFormat.PNG, 100, it) }
            if (png.file.length() <= ImageUploader.MAX_BYTES) return png
            files.discard(png)
        }
        // JPEG has no see-through parts and would turn them black.
        Canvas(drawn).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
        val jpeg = files.store("image/jpeg") { drawn.write(Bitmap.CompressFormat.JPEG, ImageUploader.REDRAWN_QUALITY, it) }
        if (jpeg.file.length() <= ImageUploader.MAX_BYTES) return jpeg
        files.discard(jpeg)
        throw PictureTooLargeException()
    }

    /** A full storage is not thrown by Android here, only told. */
    private fun Bitmap.write(format: Bitmap.CompressFormat, quality: Int, out: OutputStream) {
        if (!compress(format, quality, out)) throw IOException("The picture cannot be written")
    }

    /** Upright, as Android turns a photo by its EXIF, and with its longer side at most [side]. */
    private fun decode(file: File, side: Int): Bitmap {
        memory.check(file)
        var animated = false
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            animated = info.isAnimated
            // In memory the pixels can be read for the mosaic and drawn into a file.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longer = max(info.size.width, info.size.height)
            if (longer > side) {
                val scale = side.toFloat() / longer
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
        if (animated) {
            bitmap.recycle()
            throw AnimatedPictureException()
        }
        return bitmap
    }

    private companion object {
        /** 16 MB at most, as for every other picture the app shows. */
        const val OPEN_SIDE = 2048

        /** 64 MB at most while it is drawn; a photo larger than that comes out smaller. */
        const val DRAWN_SIDE = 4096
    }
}

internal class DecodedPicture(private val bitmap: Bitmap) : OpenPicture {
    override val size = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

    // Shared with the file drawn in the end, so it hides exactly what the editor showed as hidden.
    private val mosaic = mosaicOf(bitmap)

    override fun drawOn(canvas: Canvas) = canvas.drawBitmap(bitmap, 0f, 0f, smooth)

    override fun marks() = MarkPainter(mosaic, size)
}

/** Draws marks in the picture's own pixels; what it has worked out for one is kept while it is drawn. */
internal class MarkPainter(mosaic: Bitmap, size: Size) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { drawsLines() }
    private val pixelating = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        drawsLines()
        shader = BitmapShader(mosaic, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_NEAREST
            setLocalMatrix(Matrix().apply { setScale(size.width / mosaic.width, size.height / mosaic.height) })
        }
    }
    private var paths = IdentityHashMap<Stroke, Path>()
    private var layouts = IdentityHashMap<TextMark, StaticLayout>()

    fun draw(canvas: Canvas, marks: List<Mark>) {
        val drawnPaths = IdentityHashMap<Stroke, Path>()
        val drawnLayouts = IdentityHashMap<TextMark, StaticLayout>()
        fun drawStroke(stroke: Stroke, paint: Paint) {
            paint.strokeWidth = stroke.width + SOFT_EDGE
            canvas.drawPath(drawnPaths.getOrPut(stroke) { paths[stroke] ?: pathOf(stroke.points) }, paint)
        }
        // Under everything else: the blocks come from the picture itself, and over a line drawn to
        // hide something they would bring a part of it back.
        marks.forEach { if (it is Stroke && it.color == null) drawStroke(it, pixelating) }
        marks.forEach { mark ->
            when (mark) {
                is Stroke -> mark.color?.let { drawStroke(mark, pen.apply { color = it }) }
                is TextMark -> {
                    val layout = drawnLayouts.getOrPut(mark) { layouts[mark] ?: layoutOf(mark) }
                    canvas.withTranslation(mark.center.x, mark.center.y) {
                        rotate(mark.rotation)
                        translate(-layout.width / 2f, -layout.height / 2f)
                        layout.draw(this)
                    }
                }
            }
        }
        paths = drawnPaths
        layouts = drawnLayouts
    }

    /** How much room [text] takes, before it is turned. */
    fun sizeOf(text: TextMark): Size {
        val layout = layouts.getOrPut(text) { layoutOf(text) }
        return Size(layout.width.toFloat(), layout.height.toFloat())
    }

    private fun Paint.drawsLines() {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /** Curves from the middle of one piece to the next, so a quick stroke has no corners. */
    private fun pathOf(points: List<Offset>) = Path().apply {
        val first = points.first()
        moveTo(first.x, first.y)
        for (i in 1 until points.lastIndex) {
            val middle = (points[i] + points[i + 1]) / 2f
            quadTo(points[i].x, points[i].y, middle.x, middle.y)
        }
        // A line of no length is not drawn everywhere, and a tap should leave a dot.
        val last = points.last()
        lineTo(last.x + if (points.size == 1) 0.01f else 0f, last.y)
    }

    private fun layoutOf(mark: TextMark): StaticLayout {
        // Linear, so the lines break in the same places in the larger file.
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            color = mark.color
            textSize = mark.size
            typeface = Typeface.DEFAULT_BOLD
        }
        val width = ceil(min(Layout.getDesiredWidth(mark.text, paint), mark.maxWidth)).toInt().coerceAtLeast(1)
        return StaticLayout.Builder.obtain(mark.text, 0, mark.text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()
    }
}

/** Turns what is drawn next, a picture of [size], clockwise around its corner and back into view. */
internal fun Canvas.turn(quarterTurns: Int, size: Size) {
    when (quarterTurns) {
        1 -> translate(size.height, 0f)
        2 -> translate(size.width, size.height)
        3 -> translate(0f, size.width)
    }
    rotate(90f * quarterTurns)
}

/**
 * What a stroke is wider than its brush, in the picture's pixels. At its soft edge the picture shows
 * through, and zoomed in, a stroke thinner than a pixel would be nothing but edge.
 */
private const val SOFT_EDGE = 3f

/** Along the longer side. So few that on a screenshot one covers several letters, which finer ones could give away. */
private const val MOSAIC_BLOCKS = 32

/** In pixels. On a small picture there are fewer blocks instead, or they would be the picture itself. */
private const val SMALLEST_BLOCK = 12

/** [bitmap] with one pixel for each block. */
private fun mosaicOf(bitmap: Bitmap): Bitmap {
    val longer = max(bitmap.width, bitmap.height)
    val scale = min(MOSAIC_BLOCKS, longer / SMALLEST_BLOCK).toFloat() / longer
    val width = (bitmap.width * scale).roundToInt().coerceIn(1, bitmap.width)
    val height = (bitmap.height * scale).roundToInt().coerceIn(1, bitmap.height)
    // Halved step by step: scaled at once, a block would take the color of a few pixels in it.
    var smaller = bitmap
    while (smaller.width >= width * 2 && smaller.height >= height * 2) smaller = smaller.scale(smaller.width / 2, smaller.height / 2)
    smaller = smaller.scale(width, height)
    // Never see-through: what lies under a pixelated part must not show.
    return createBitmap(width, height).also { mosaic ->
        Canvas(mosaic).apply {
            drawColor(Color.WHITE)
            drawBitmap(smaller, 0f, 0f, null)
        }
    }
}
