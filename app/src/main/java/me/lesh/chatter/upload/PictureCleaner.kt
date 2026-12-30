package me.lesh.chatter.upload

import okio.buffer
import okio.source
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32

/** A picture that could not be read as the format it claims to be. */
class UnreadablePictureException(message: String) : IOException(message)

/**
 * Takes out of a picture what can tell where, when and with what it was taken: EXIF (with the
 * location, all but how the picture is turned), XMP, IPTC, Content Credentials, comments and the
 * like. PNG, WebP and GIF keep only the parts known to draw the picture, so what an app adds of its
 * own goes too. The image data is not touched, so nothing is recompressed and animations stay;
 * [clean] returns null for every format but these three and JPEG, which then has to be drawn anew.
 * Free of Android for the tests.
 */
object PictureCleaner {
    /** The format [bytes] are in, read from their first bytes; null for anything but the four above. */
    fun typeOf(bytes: ByteArray): String? = when {
        bytes.size >= 3 && u8(bytes, 0) == 0xFF && u8(bytes, 1) == 0xD8 && u8(bytes, 2) == 0xFF -> "image/jpeg"
        startsWith(bytes, 0, PNG_SIGNATURE) -> "image/png"
        bytes.size >= 12 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(bytes, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "image/webp"
        bytes.size >= 6 && String(bytes, 0, 6, Charsets.ISO_8859_1).let { it == "GIF87a" || it == "GIF89a" } -> "image/gif"
        else -> null
    }

    /** [bytes] without their metadata, or null when [type] is not one of the four formats above. */
    fun clean(bytes: ByteArray, type: String): ByteArray? = when (type.lowercase()) {
        "image/jpeg", "image/jpg" -> jpeg(bytes)
        "image/png" -> png(bytes)
        "image/webp" -> webp(bytes)
        "image/gif" -> gif(bytes)
        else -> null
    }

    // JPEG: segments up to the image data, each a marker and a length that counts itself.

    // Kept: APP0 (JFIF), APP2 with a colour profile and APP14 (Adobe), which are needed to show the
    // picture right, and every segment that is not an APPn or a comment.
    private const val APP0_JFIF = 0xE0
    private const val APP1 = 0xE1
    private const val APP2 = 0xE2
    private const val APP14_ADOBE = 0xEE
    private const val COMMENT = 0xFE
    private const val START_OF_SCAN = 0xDA
    private const val END_OF_IMAGE = 0xD9
    private val RESTART_MARKERS = 0xD0..0xD7
    private val ICC_PROFILE = "ICC_PROFILE\u0000".toByteArray(Charsets.ISO_8859_1)
    private val EXIF = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)

    private fun jpeg(bytes: ByteArray): ByteArray {
        if (bytes.size < 4 || u8(bytes, 0) != 0xFF || u8(bytes, 1) != 0xD8) throw UnreadablePictureException("Not a JPEG")
        // Remembered instead of copied: with a photo of many megabytes every copy counts.
        val kept = ArrayList<IntRange>()
        var startsWithJfif = false
        var orientation = 1
        var pos = 2
        var reachedImage = false
        while (pos + 2 <= bytes.size) {
            if (u8(bytes, pos) != 0xFF) throw UnreadablePictureException("Broken JPEG segment")
            val marker = u8(bytes, pos + 1)
            // Fill bytes between segments.
            if (marker == 0xFF) {
                pos++
                continue
            }
            if (marker == END_OF_IMAGE) {
                // Nothing after it is kept: an Ultra HDR photo carries a second picture with its own
                // metadata there, and some apps append more.
                kept += pos until pos + 2
                break
            }
            if (pos + 4 > bytes.size) throw UnreadablePictureException("Broken JPEG segment")
            val length = u16be(bytes, pos + 2)
            val end = pos + 2 + length
            if (length < 2 || end > bytes.size) throw UnreadablePictureException("Broken JPEG segment")
            if (marker == START_OF_SCAN) {
                // A progressive JPEG has several scans, and comments or APPn segments may sit between
                // them, so the walk goes on after the scan's data instead of keeping the rest whole.
                val dataEnd = endOfScanData(bytes, end)
                kept += pos until dataEnd
                reachedImage = true
                pos = dataEnd
                continue
            }
            val keep = when (marker) {
                APP1 -> {
                    if (startsWith(bytes, pos + 4, EXIF)) orientation = exifOrientation(bytes, pos + 4 + EXIF.size, end) ?: orientation
                    false
                }
                APP0_JFIF, APP14_ADOBE -> true
                APP2 -> startsWith(bytes, pos + 4, ICC_PROFILE)
                in 0xE3..0xEF, COMMENT -> false
                else -> true
            }
            if (keep) {
                if (marker == APP0_JFIF && kept.isEmpty()) startsWithJfif = true
                kept += pos until end
            }
            pos = end
        }
        if (!reachedImage) throw UnreadablePictureException("JPEG without image data")
        // The only EXIF that stays: without it a photo taken upright would show on its side.
        val rotation = if (orientation != 1) orientationOnly(orientation) else ByteArray(0)
        val out = ByteArray(2 + rotation.size + kept.sumOf { it.last - it.first + 1 })
        bytes.copyInto(out, 0, 0, 2)
        var at = 2
        // Right after the start, or after a JFIF segment, which must come first.
        val rotationAfter = if (startsWithJfif) 1 else 0
        kept.forEachIndexed { i, part ->
            if (i == rotationAfter) {
                rotation.copyInto(out, at)
                at += rotation.size
            }
            bytes.copyInto(out, at, part.first, part.last + 1)
            at += part.last - part.first + 1
        }
        return out
    }

    /**
     * Where the coded image data from [start] on ends: at the next marker that is neither a stuffed
     * FF 00 nor a restart marker, or at the end of the file when none follows.
     */
    private fun endOfScanData(bytes: ByteArray, start: Int): Int {
        var i = start
        while (i < bytes.size - 1) {
            if (u8(bytes, i) == 0xFF) {
                val next = u8(bytes, i + 1)
                if (next != 0x00 && next != 0xFF && next !in RESTART_MARKERS) return i
            }
            i++
        }
        return bytes.size
    }

    /** The Orientation tag of the TIFF block from [start] to [end]; null when it has none. */
    private fun exifOrientation(bytes: ByteArray, start: Int, end: Int): Int? {
        if (start + 8 > end) return null
        val little = when {
            bytes[start] == 'I'.code.toByte() && bytes[start + 1] == 'I'.code.toByte() -> true
            bytes[start] == 'M'.code.toByte() && bytes[start + 1] == 'M'.code.toByte() -> false
            else -> return null
        }
        fun u16(at: Int) = if (little) u8(bytes, at) or (u8(bytes, at + 1) shl 8) else u16be(bytes, at)
        fun u32(at: Int) = if (little) u16(at) or (u16(at + 2) shl 16) else (u16(at) shl 16) or u16(at + 2)
        val ifd = start + u32(start + 4)
        // A broken offset can be past what an Int holds, and negative then.
        if (ifd !in start..end - 2) return null
        val entries = u16(ifd)
        for (i in 0 until entries) {
            val entry = ifd + 2 + i * 12
            if (entry + 12 > end) return null
            if (u16(entry) == ORIENTATION_TAG) return u16(entry + 8).takeIf { it in 1..8 }
        }
        return null
    }

    private const val ORIENTATION_TAG = 0x0112

    /** An APP1 segment with nothing but the Orientation tag, so a photo turned on its side stays upright. */
    private fun orientationOnly(orientation: Int): ByteArray {
        val body = EXIF + orientationTiff(orientation)
        return byteArrayOf(0xFF.toByte(), APP1.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body
    }

    /** EXIF's own format with that one tag, as PNG and WebP hold it. */
    private fun orientationTiff(orientation: Int) = byteArrayOf(
        'M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, // big-endian, IFD0 at 8
        0, 1, // one entry
        0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0, // Orientation, SHORT, 1
        0, 0, 0, 0, // no next IFD
    )

    // PNG: chunks of length, type, data and CRC after an eight-byte signature.

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Optional chunks that change how the picture looks: colours, see-through parts, pixel density and frames. */
    private val PNG_KEPT = setOf(
        "cHRM", "cICP", "cLLI", "gAMA", "iCCP", "mDCV", "sBIT", "sRGB",
        "bKGD", "pHYs", "tRNS",
        "acTL", "fcTL", "fdAT",
    )

    private fun png(bytes: ByteArray): ByteArray {
        if (!startsWith(bytes, 0, PNG_SIGNATURE)) throw UnreadablePictureException("Not a PNG")
        val out = ByteArrayOutputStream(bytes.size)
        out.write(PNG_SIGNATURE)
        var pos = PNG_SIGNATURE.size
        var ended = false
        while (pos + 12 <= bytes.size) {
            val length = u32be(bytes, pos)
            val end = pos + 12 + length
            if (length < 0 || end > bytes.size) throw UnreadablePictureException("Broken PNG chunk")
            val kind = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            // PNG marks a chunk no picture can be drawn without by a capital first letter.
            if (kind[0] in 'A'..'Z' || kind in PNG_KEPT) out.write(bytes, pos, end - pos)
            if (kind == "eXIf") exifOrientation(bytes, pos + 8, end - 4)?.takeIf { it != 1 }?.let { out.write(pngOrientation(it)) }
            pos = end
            if (kind == "IEND") {
                ended = true
                break
            }
        }
        if (!ended) throw UnreadablePictureException("PNG without end")
        return out.toByteArray()
    }

    /** An `eXIf` chunk with nothing but the Orientation tag. */
    private fun pngOrientation(orientation: Int): ByteArray {
        val tiff = orientationTiff(orientation)
        val checked = "eXIf".toByteArray(Charsets.ISO_8859_1) + tiff
        return be32(tiff.size) + checked + be32(CRC32().apply { update(checked) }.value.toInt())
    }

    /** Whether [input] is a PNG with several frames, which its `acTL` chunk before the image data tells. */
    fun isAnimatedPng(input: InputStream): Boolean = try {
        val source = input.source().buffer()
        if (!source.readByteArray(PNG_SIGNATURE.size.toLong()).contentEquals(PNG_SIGNATURE)) return false
        var kind: String
        do {
            val length = source.readInt().toLong() and 0xFFFFFFFFL
            kind = source.readUtf8(4)
            if (kind != "acTL" && kind != "IDAT") source.skip(length + 4)
        } while (kind != "acTL" && kind != "IDAT")
        kind == "acTL"
    } catch (_: EOFException) {
        false
    }

    // WebP: a RIFF file of chunks, each a four-letter name, a little-endian size and the data, padded to even.

    private const val VP8X_EXIF = 0x08
    private const val VP8X_XMP = 0x04

    /** The image data, see-through parts, colour profile and frames. */
    private val WEBP_KEPT = setOf("VP8 ", "VP8L", "ALPH", "ICCP", "ANIM", "ANMF")
    private val VP8X = "VP8X".toByteArray(Charsets.ISO_8859_1)

    private fun webp(bytes: ByteArray): ByteArray {
        if (bytes.size < 12 || String(bytes, 0, 4, Charsets.ISO_8859_1) != "RIFF" || String(bytes, 8, 4, Charsets.ISO_8859_1) != "WEBP") {
            throw UnreadablePictureException("Not a WebP")
        }
        val chunks = ByteArrayOutputStream(bytes.size)
        var turned = false
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val kind = String(bytes, pos, 4, Charsets.ISO_8859_1)
            val size = u32le(bytes, pos + 4)
            val end = pos + 8 + size + (size and 1)
            if (size < 0 || pos + 8 + size > bytes.size) throw UnreadablePictureException("Broken WebP chunk")
            val padded = minOf(end, bytes.size)
            when (kind) {
                "EXIF" -> {
                    // Some apps put JPEG's marker in front.
                    val tiff = pos + 8 + if (startsWith(bytes, pos + 8, EXIF)) EXIF.size else 0
                    exifOrientation(bytes, tiff, pos + 8 + size)?.takeIf { it != 1 }?.let {
                        val rotation = orientationTiff(it)
                        chunks.write("EXIF".toByteArray(Charsets.ISO_8859_1) + le32(rotation.size) + rotation)
                        turned = true
                    }
                }
                "VP8X" -> {
                    val chunk = bytes.copyOfRange(pos, padded)
                    // The header says which chunks follow; it must not promise the ones taken out.
                    chunk[8] = (chunk[8].toInt() and (VP8X_EXIF or VP8X_XMP).inv()).toByte()
                    chunks.write(chunk)
                }
                in WEBP_KEPT -> chunks.write(bytes, pos, padded - pos)
            }
            pos = end
        }
        val body = chunks.toByteArray()
        if (turned && startsWith(body, 0, VP8X)) body[8] = (body[8].toInt() or VP8X_EXIF).toByte()
        val riffSize = 4 + body.size
        return "RIFF".toByteArray(Charsets.ISO_8859_1) + le32(riffSize) + "WEBP".toByteArray(Charsets.ISO_8859_1) + body
    }

    // GIF: header, screen descriptor and colour table, then blocks until the trailer.

    private const val GIF_EXTENSION = 0x21
    private const val GIF_IMAGE = 0x2C
    private const val GIF_TRAILER = 0x3B
    private const val GIF_FRAME_CONTROL = 0xF9
    private const val GIF_APPLICATION = 0xFF

    /** The loop count under its two names, and the colour profile. */
    private val GIF_APPLICATIONS_KEPT = setOf("NETSCAPE2.0", "ANIMEXTS1.0", "ICCRGBG1012")

    private fun gif(bytes: ByteArray): ByteArray {
        if (bytes.size < 13 || !String(bytes, 0, 3, Charsets.ISO_8859_1).equals("GIF", ignoreCase = false)) {
            throw UnreadablePictureException("Not a GIF")
        }
        val out = ByteArrayOutputStream(bytes.size)
        val packed = u8(bytes, 10)
        var pos = 13 + if (packed and 0x80 != 0) 3 * (1 shl ((packed and 0x07) + 1)) else 0
        if (pos > bytes.size) throw UnreadablePictureException("Broken GIF header")
        out.write(bytes, 0, pos)
        while (pos < bytes.size) {
            when (u8(bytes, pos)) {
                GIF_TRAILER -> {
                    out.write(GIF_TRAILER)
                    return out.toByteArray()
                }
                GIF_EXTENSION -> {
                    if (pos + 2 > bytes.size) throw UnreadablePictureException("Broken GIF extension")
                    val label = u8(bytes, pos + 1)
                    val end = skipSubBlocks(bytes, pos + 2)
                    val keep = label == GIF_FRAME_CONTROL ||
                        (label == GIF_APPLICATION && pos + 14 <= bytes.size && String(bytes, pos + 3, 11, Charsets.ISO_8859_1) in GIF_APPLICATIONS_KEPT)
                    if (keep) out.write(bytes, pos, end - pos)
                    pos = end
                }
                GIF_IMAGE -> {
                    if (pos + 10 > bytes.size) throw UnreadablePictureException("Broken GIF frame")
                    val local = u8(bytes, pos + 9)
                    val table = if (local and 0x80 != 0) 3 * (1 shl ((local and 0x07) + 1)) else 0
                    // Descriptor, colour table, the LZW code size, then the data blocks.
                    val end = skipSubBlocks(bytes, pos + 10 + table + 1)
                    out.write(bytes, pos, end - pos)
                    pos = end
                }
                else -> throw UnreadablePictureException("Broken GIF block")
            }
        }
        throw UnreadablePictureException("GIF without end")
    }

    /** The position after the data sub-blocks starting at [start], each led by its size, the last one empty. */
    private fun skipSubBlocks(bytes: ByteArray, start: Int): Int {
        var pos = start
        while (true) {
            if (pos >= bytes.size) throw UnreadablePictureException("Broken GIF data")
            val size = u8(bytes, pos)
            pos += 1 + size
            if (size == 0) return pos
        }
    }

    private fun u8(bytes: ByteArray, at: Int) = bytes[at].toInt() and 0xFF
    private fun u16be(bytes: ByteArray, at: Int) = (u8(bytes, at) shl 8) or u8(bytes, at + 1)
    private fun u32be(bytes: ByteArray, at: Int) = (u16be(bytes, at) shl 16) or u16be(bytes, at + 2)
    private fun u32le(bytes: ByteArray, at: Int) = u8(bytes, at) or (u8(bytes, at + 1) shl 8) or (u8(bytes, at + 2) shl 16) or (u8(bytes, at + 3) shl 24)
    private fun be32(value: Int) = le32(value).reversedArray()
    private fun le32(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())

    private fun startsWith(bytes: ByteArray, at: Int, prefix: ByteArray): Boolean =
        at + prefix.size <= bytes.size && prefix.indices.all { bytes[at + it] == prefix[it] }
}
