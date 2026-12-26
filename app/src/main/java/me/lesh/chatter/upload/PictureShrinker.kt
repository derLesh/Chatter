package me.lesh.chatter.upload

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.lesh.chatter.debug.AppLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Makes a picture smaller for its upload. It is written anew from its pixels, upright and with
 * nothing of what the original file carried beside them, such as the place.
 */
internal object PictureShrinker {
    class Shrunk(val bytes: ByteArray, val type: String)

    /** Along the longer side. Enough to fill a phone's screen and to zoom in a little. */
    private const val LONGER_SIDE = 2560

    /** The shorter side is not made smaller than this, so a long screenshot or a panorama stays readable. */
    private const val SHORTER_SIDE = 1440

    private const val JPEG_QUALITY = 88

    /** Two photos at once could take more memory than an older phone has left. */
    private val oneAtATime = Mutex()

    /**
     * What [source] holds in at most [maxBytes], or null if it is better sent as it is: animated,
     * HDR, unreadable, not small enough even then, or too large for the memory left. [open] reads
     * the same file.
     */
    suspend fun shrink(source: ImageDecoder.Source, open: () -> InputStream, maxBytes: Int): Shrunk? = oneAtATime.withLock {
        withContext(Dispatchers.IO) {
            try {
                // Android would show an animated PNG as a still picture and not say so.
                if (open().use(PictureCleaner::isAnimatedPng)) null else decode(source)?.let { write(it, maxBytes) }
            } catch (e: IOException) {
                AppLog.w(TAG, "A picture could not be shrunk", e)
                null
            } catch (e: OutOfMemoryError) {
                AppLog.w(TAG, "Not enough memory to shrink a picture", e)
                null
            }
        }
    }

    private fun decode(source: ImageDecoder.Source): Bitmap? {
        var animated = false
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            animated = info.isAnimated
            // In memory the pixels can be read for see-through parts and written into a file.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val size = shrunkSize(info.size.width, info.size.height)
            // The decoder skips pixels while reading a JPEG, so one of 200 megapixels is not held whole.
            decoder.setTargetSize(size.first, size.second)
        }
        val plain = if (animated) null else bitmap.inEightBits()
        if (plain !== bitmap) bitmap.recycle()
        if (plain == null) return null
        // An Ultra HDR photo looks right without its brightness map, only less bright.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) plain.gainmap = null
        return plain
    }

    /** With eight bits per color, as in a JPEG; null for HDR, which would come out pale in one. */
    private fun Bitmap.inEightBits(): Bitmap? = when {
        config == Bitmap.Config.ARGB_8888 -> this
        // Some formats, AVIF for one, are read with more bits even when they hold a plain picture.
        colorSpace in PLAIN_COLORS -> copy(Bitmap.Config.ARGB_8888, false)
        else -> null
    }

    private fun write(bitmap: Bitmap, maxBytes: Int): Shrunk? = try {
        val out = LimitedBytes(maxBytes)
        // JPEG has no see-through parts and would turn them black.
        val seeThrough = bitmap.isSeeThrough()
        val format = if (seeThrough) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        if (bitmap.compress(format, JPEG_QUALITY, out)) Shrunk(out.toByteArray(), if (seeThrough) "image/png" else "image/jpeg") else null
    } finally {
        bitmap.recycle()
    }

    /** Looks at the pixels: many screenshots are saved with room for see-through parts and have none. */
    private fun Bitmap.isSeeThrough(): Boolean {
        if (!hasAlpha()) return false
        val row = IntArray(width)
        return (0 until height).any { y ->
            getPixels(row, 0, width, 0, y, width, 1)
            row.any { it ushr 24 != 0xFF }
        }
    }

    /** Fails past [max] bytes, on which [Bitmap.compress] stops and returns false. */
    private class LimitedBytes(private val max: Int) : ByteArrayOutputStream() {
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (size() + len > max) throw IOException("The picture is not small enough")
            super.write(b, off, len)
        }
    }

    /** Width and height for a picture of [width] x [height], in the same shape and never larger. */
    internal fun shrunkSize(width: Int, height: Int): Pair<Int, Int> {
        val wanted = max(LONGER_SIDE.toDouble() / max(width, height), SHORTER_SIDE.toDouble() / min(width, height))
        val possible = sqrt(ImageUploader.MAX_DRAWN_PIXELS.toDouble() / width / height)
        val scale = minOf(1.0, wanted, possible)
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }

    private val PLAIN_COLORS = listOf(ColorSpace.Named.SRGB, ColorSpace.Named.EXTENDED_SRGB, ColorSpace.Named.DISPLAY_P3).map(ColorSpace::get)
    private const val TAG = "Upload"
}
