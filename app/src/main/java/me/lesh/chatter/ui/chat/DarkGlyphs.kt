package me.lesh.chatter.ui.chat

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import coil3.size.Size
import coil3.transform.Transformation

/**
 * Site icons that are a dark shape on a see-through background, such as GitHub's black cat. On a
 * dark chat they would vanish, so they are drawn in the text color instead, the way sites like
 * GitHub switch to a light icon in a dark browser. Icons with colors or a background of their own
 * stay as they are.
 */
internal object DarkGlyphs {
    /** Below this, a pixel is too faint to count as part of the shape. */
    private const val SOLID_ALPHA = 0x80
    /** Brightest channel of a pixel that still counts as dark, of 255. */
    private const val DARK_CHANNEL = 0x50
    /** Share of the shape that may be lighter, for smoothed edges. */
    private const val LIGHT_SHARE = 0.05f
    /** Share of the icon that must be see-through; a dark square has no shape to recolor. */
    private const val CLEAR_SHARE = 0.1f

    /** Whether [pixels], as ARGB, are a dark shape on a see-through background. */
    fun isDarkGlyph(pixels: IntArray): Boolean {
        var solid = 0
        var light = 0
        for (p in pixels) {
            if (p ushr 24 < SOLID_ALPHA) continue
            solid++
            val brightest = maxOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF)
            if (brightest > DARK_CHANNEL) light++
        }
        if (solid == 0 || pixels.size - solid < pixels.size * CLEAR_SHARE) return false
        return light <= solid * LIGHT_SHARE
    }

    /** [pixels] in [color], each keeping its own alpha, so smoothed edges stay smooth. */
    fun recolor(pixels: IntArray, color: Int): IntArray {
        val rgb = color and 0xFFFFFF
        return IntArray(pixels.size) { i -> (pixels[i] and 0xFF000000.toInt()) or rgb }
    }

    /** Recolors a dark glyph to [color], as ARGB; leaves every other icon alone. */
    class Lighten(private val color: Int) : Transformation() {
        override val cacheKey = "dark-glyph-${Integer.toHexString(color)}"

        override suspend fun transform(input: Bitmap, size: Size): Bitmap {
            val pixels = IntArray(input.width * input.height)
            input.getPixels(pixels, 0, input.width, 0, 0, input.width, input.height)
            if (!isDarkGlyph(pixels)) return input
            return createBitmap(input.width, input.height).apply {
                setPixels(recolor(pixels, color), 0, input.width, 0, 0, input.width, input.height)
            }
        }
    }
}
