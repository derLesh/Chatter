package me.lesh.chatter.net

import coil3.decode.DecodeUtils
import coil3.gif.isAnimatedHeif
import okio.Buffer
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.IOException

/**
 * What a picture takes in memory in its full size, in bytes, however small it is shown. Most files
 * are unpacked row by row and take next to nothing; the others come whole first.
 */
class PictureNeeds(
    /** While it is decoded, and again for each frame of an animation. */
    val decoding: Long,
    val animated: Boolean = false,
    /** For as long as it is shown. */
    val playing: Long = 0,
) {
    companion object {
        // Measured on Android 14, rounded up.
        private const val GIF_BYTES_PER_PIXEL = 4
        private const val PNG_BYTES_PER_PIXEL = 4
        private const val WEBP_BYTES_PER_PIXEL = 5
        private const val BRIGHTNESS_MAP_BYTES_PER_PIXEL = 4

        /** HEIC, AVIF and what else Android reads, and every header that is not understood. */
        private const val OTHER_BYTES_PER_PIXEL = 8

        private val JPEG = "ffd8".decodeHex()
        private val NEXT_JPEG = "ffd8ff".decodeHex()
        private val PNG = "89504e470d0a1a0a".decodeHex()
        private val GIF = "GIF8".encodeUtf8()
        private val RIFF = "RIFF".encodeUtf8()
        private val EXIF = "Exif".encodeUtf8()
        private val ICC_PROFILE = "ICC_PROFILE".encodeUtf8()

        /**
         * Reads the header at the start of [file]. [pixels] is asked for the formats Android itself
         * has to measure, and is 0 for what it cannot read. A GIF is one of them: its first frame may
         * be larger than the size it states.
         */
        fun of(file: BufferedSource, pixels: () -> Long): PictureNeeds {
            fun other() = PictureNeeds(pixels() * OTHER_BYTES_PER_PIXEL)
            return try {
                when {
                    file.rangeEquals(0, JPEG) -> PictureNeeds(jpeg(file))
                    file.rangeEquals(0, PNG) -> PictureNeeds(png(file))
                    file.rangeEquals(0, RIFF) -> webp(file)
                    file.rangeEquals(0, GIF) -> (pixels() * GIF_BYTES_PER_PIXEL).let { PictureNeeds(it, animated = true, playing = it) }
                    DecodeUtils.isAnimatedHeif(file) -> (pixels() * OTHER_BYTES_PER_PIXEL).let { PictureNeeds(it, animated = true, playing = it) }
                    else -> other()
                }
            } catch (_: IOException) {
                other()
            }
        }

        private fun png(file: BufferedSource): Long {
            file.skip(16)
            val pixels = pixels(file.readInt(), file.readInt())
            val bitsPerColor = file.readByte().toInt()
            file.skip(3)
            val interlaced = file.readByte().toInt() != 0
            return if (interlaced) pixels * PNG_BYTES_PER_PIXEL * (if (bitsPerColor > 8) 2 else 1) else 0
        }

        private fun webp(file: BufferedSource): PictureNeeds {
            file.skip(12)
            var canvas = 0L
            while (true) {
                val chunk = file.readUtf8(4)
                val size = file.readIntLe().toLong() and 0xFFFFFFFF
                when (chunk) {
                    "VP8X" -> {
                        if (size < 10) throw IOException("Broken WebP header")
                        val animated = file.readByte().toInt() and 0x02 != 0
                        file.skip(3)
                        canvas = pixels(readThreeBytes(file) + 1, readThreeBytes(file) + 1)
                        if (animated) return PictureNeeds(canvas * WEBP_BYTES_PER_PIXEL, animated = true)
                        file.skip(size - 10 + size % 2)
                    }
                    "VP8L" -> {
                        file.skip(1)
                        val sides = file.readIntLe()
                        return PictureNeeds(pixels((sides and 0x3FFF) + 1, (sides shr 14 and 0x3FFF) + 1) * WEBP_BYTES_PER_PIXEL)
                    }
                    // The transparent parts, stored apart from the colors and without loss.
                    "ALPH" -> return PictureNeeds(canvas * WEBP_BYTES_PER_PIXEL)
                    "VP8 " -> return PictureNeeds(0)
                    else -> file.skip(size + size % 2)
                }
            }
        }

        private fun readThreeBytes(file: BufferedSource) = (file.readShortLe().toInt() and 0xFFFF) or (readByte(file) shl 16)

        /**
         * The largest of the JPEGs in [file]: an Ultra HDR photo has a second one behind the first,
         * its brightness map, which is unpacked too and states a size of its own.
         */
        private fun jpeg(file: BufferedSource): Long {
            val photo = jpegHeader(file)
            var most = photo.decoding
            while (photo.namesOthers && skipToNextJpeg(file)) {
                val map = try {
                    jpegHeader(file)
                } catch (_: IOException) {
                    continue
                }
                most = maxOf(most, map.decoding + map.pixels * BRIGHTNESS_MAP_BYTES_PER_PIXEL)
            }
            return most
        }

        private class JpegHeader(val pixels: Long, val decoding: Long, val namesOthers: Boolean)

        /** Reads up to the image data. */
        private fun jpegHeader(file: BufferedSource): JpegHeader {
            file.skip(2)
            var pixels = 0L
            var components = 0
            var unpacked = 0L
            var inPasses = false
            var namesOthers = false
            while (true) {
                while (readByte(file) != 0xFF) Unit
                var marker = readByte(file)
                while (marker == 0xFF) marker = readByte(file)
                // These stand alone; every other one says how long it is, itself included.
                if (marker in 0xD0..0xD8 || marker <= 0x01) continue
                if (marker == 0xD9) throw IOException("JPEG without image data")
                val length = (file.readShort().toInt() and 0xFFFF) - 2L
                if (length < 0) throw IOException("Broken JPEG segment")
                file.require(length)
                val segment = Buffer().also { file.readFully(it, length) }
                when {
                    marker == 0xDA -> {
                        if (components == 0) throw IOException("JPEG without a size")
                        // Rows can be finished one by one only when one pass brings all of their colors.
                        val whole = inPasses || readByte(segment) < components
                        return JpegHeader(pixels, if (whole) unpacked else 0, namesOthers)
                    }
                    marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC -> {
                        segment.skip(1)
                        val height = segment.readShort().toInt() and 0xFFFF
                        pixels = pixels(segment.readShort().toInt() and 0xFFFF, height)
                        components = readByte(segment)
                        unpacked = coefficients(segment, components, pixels) * 2
                        inPasses = marker and 0x03 == 0x02
                    }
                    marker == 0xE1 && !segment.rangeEquals(0, EXIF) -> namesOthers = true
                    marker == 0xE2 && !segment.rangeEquals(0, ICC_PROFILE) -> namesOthers = true
                }
            }
        }

        /** Three per pixel in full color; half that where colors are stored at half the size, as usual. */
        private fun coefficients(segment: Buffer, components: Int, pixels: Long): Long {
            var largest = 1L
            var sum = 0L
            repeat(components) {
                segment.skip(1)
                val sampling = readByte(segment)
                segment.skip(1)
                val samples = (sampling shr 4).toLong() * (sampling and 0x0F)
                largest = maxOf(largest, samples)
                sum += samples
            }
            return pixels * sum / largest
        }

        /** Image data never holds these bytes in a row. */
        private fun skipToNextJpeg(file: BufferedSource): Boolean {
            while (file.request(NEXT_JPEG.size.toLong())) {
                val at = file.buffer.indexOf(NEXT_JPEG)
                if (at >= 0) {
                    file.skip(at)
                    return true
                }
                file.skip(file.buffer.size - NEXT_JPEG.size + 1)
            }
            return false
        }

        private fun readByte(file: BufferedSource) = file.readByte().toInt() and 0xFF

        /** Unsigned, and capped so that no header can make the numbers overflow. */
        private fun pixels(width: Int, height: Int): Long {
            val area = width.toUInt().toLong().coerceAtMost(1L shl 30) * height.toUInt().toLong().coerceAtMost(1L shl 30)
            return area.coerceAtMost(1L shl 40)
        }
    }
}
