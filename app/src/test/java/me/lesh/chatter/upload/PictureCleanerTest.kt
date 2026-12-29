package me.lesh.chatter.upload

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/**
 * What leaves a picture before it is uploaded: each made-up file below carries "SECRET" where a
 * camera puts the location, the time or a comment, and the parts that draw the picture.
 */
class PictureCleanerTest {
    private fun bytes(vararg parts: Any): ByteArray = ByteArrayOutputStream().apply {
        parts.forEach { part ->
            when (part) {
                is ByteArray -> write(part)
                is String -> write(part.toByteArray(Charsets.ISO_8859_1))
                is Int -> write(part)
                else -> error("Unknown part $part")
            }
        }
    }.toByteArray()

    private fun ByteArray.has(text: String) = String(this, Charsets.ISO_8859_1).contains(text)

    private fun jpegSegment(marker: Int, body: ByteArray) =
        bytes(0xFF, marker, (body.size + 2) shr 8, (body.size + 2) and 0xFF, body)

    /** Big-endian TIFF with Orientation 6 (turned right) and a pointer to GPS data. */
    private val exif = bytes(
        "Exif", 0, 0, "MM", 0, 42, 0, 0, 0, 8,
        0, 2,
        0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0,
        0x88, 0x25, 0, 4, 0, 0, 0, 1, 0, 0, 0, 38,
        0, 0, 0, 0,
        "SECRET GPS 52.52N 13.40E",
    )
    private val jfif = jpegSegment(0xE0, bytes("JFIF", 0, 1, 1, 0, 0, 1, 0, 1, 0, 0))
    private val quantization = jpegSegment(0xDB, bytes(0, ByteArray(64) { 1 }))
    private val scan = bytes(0xFF, 0xDA, 0, 8, 1, 1, 0, 0, 63, 0, "IMAGEDATA", 0xFF, 0xD9)

    @Test
    fun aJpegKeepsOnlyItsRotation() {
        val photo = bytes(
            0xFF, 0xD8, jfif, jpegSegment(0xE1, exif), jpegSegment(0xFE, bytes("SECRET comment")),
            jpegSegment(0xED, bytes("Photoshop 3.0 SECRET")), jpegSegment(0xE2, bytes("ICC_PROFILE", 0, "colours")),
            quantization, scan,
        )
        val clean = PictureCleaner.clean(photo, "image/jpeg")!!
        assertFalse(clean.has("SECRET"))
        assertTrue(clean.has("ICC_PROFILE"))
        assertTrue(clean.has("IMAGEDATA"))
        // Start, JFIF first, then the rotation alone, then the rest as it was.
        val rotation = jpegSegment(0xE1, bytes("Exif", 0, 0, "MM", 0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0))
        val expectedStart = bytes(0xFF, 0xD8, jfif, rotation)
        assertArrayEquals(expectedStart, clean.copyOf(expectedStart.size))
        assertTrue(clean.copyOfRange(clean.size - scan.size, clean.size).contentEquals(scan))
    }

    /** An Ultra HDR photo: the gain map after the first picture brings metadata of its own. */
    @Test
    fun whatFollowsTheJpegsEndGoes() {
        val trailer = bytes(0xFF, 0xD8, jpegSegment(0xE1, bytes("http://ns.adobe.com/xap/1.0/", 0, "SECRET hdrgm")), scan)
        val clean = PictureCleaner.clean(bytes(0xFF, 0xD8, quantization, scan, trailer), "image/jpeg")!!
        assertArrayEquals(bytes(0xFF, 0xD8, quantization, scan), clean)
    }

    /** A progressive JPEG: comments and APPn segments may sit between its scans. */
    @Test
    fun metadataBetweenScansGoesToo() {
        val firstScan = bytes(0xFF, 0xDA, 0, 8, 1, 1, 0, 0, 0, 0, "COARSE", 0xFF, 0x00, 0xFF, 0xD0, "DATA")
        val huffman = jpegSegment(0xC4, bytes(0x10, ByteArray(16)))
        val photo = bytes(
            0xFF,
            0xD8,
            quantization,
            firstScan,
            jpegSegment(0xFE, bytes("SECRET comment")),
            huffman,
            jpegSegment(0xE1, bytes("http://ns.adobe.com/xap/1.0/", 0, "SECRET xmp")),
            scan,
        )
        val clean = PictureCleaner.clean(photo, "image/jpeg")!!
        assertArrayEquals(bytes(0xFF, 0xD8, quantization, firstScan, huffman, scan), clean)
    }

    @Test
    fun anUprightJpegKeepsNoExifAtAll() {
        val upright = bytes("Exif", 0, 0, "II", 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 0x01, 3, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, "SECRET")
        val clean = PictureCleaner.clean(bytes(0xFF, 0xD8, jpegSegment(0xE1, upright), quantization, scan), "image/jpeg")!!
        assertArrayEquals(bytes(0xFF, 0xD8, quantization, scan), clean)
    }

    private fun pngChunk(type: String, data: ByteArray) = bytes(0, 0, data.size shr 8, data.size and 0xFF, type, data, 0, 0, 0, 0)
    private val pngSignature = bytes(0x89, "PNG", 0x0D, 0x0A, 0x1A, 0x0A)

    @Test
    fun aPngLosesItsTextExifAndTime() {
        val header = pngChunk("IHDR", ByteArray(13))
        val image = pngChunk("IDAT", bytes("IMAGEDATA"))
        val end = pngChunk("IEND", ByteArray(0))
        val png = bytes(
            pngSignature,
            header,
            pngChunk("tEXt", bytes("Comment", 0, "SECRET")),
            pngChunk("eXIf", bytes("MM SECRET")),
            pngChunk("tIME", bytes(7, 0xE6, 11, 13, 12, 0, 0)),
            pngChunk("iTXt", bytes("XML:com.adobe.xmp SECRET")),
            image,
            end,
        )
        assertArrayEquals(bytes(pngSignature, header, image, end), PictureCleaner.clean(png, "image/png"))
    }

    private fun webpChunk(type: String, data: ByteArray) =
        bytes(type, data.size and 0xFF, (data.size shr 8) and 0xFF, 0, 0, data, if (data.size % 2 == 1) bytes(0) else ByteArray(0))

    private fun riff(body: ByteArray) =
        bytes("RIFF", (body.size + 4) and 0xFF, ((body.size + 4) shr 8) and 0xFF, 0, 0, "WEBP", body)

    @Test
    fun aWebpLosesExifAndXmpAndItsHeaderStopsPromisingThem() {
        val header = webpChunk("VP8X", bytes(0x10 or 0x08 or 0x04, 0, 0, 0, 1, 0, 0, 1, 0, 0))
        val image = webpChunk("VP8L", bytes("ODD"))
        val webp = riff(bytes(header, image, webpChunk("EXIF", bytes("SECRET GPS")), webpChunk("XMP ", bytes("<x>SECRET</x>"))))
        val clean = PictureCleaner.clean(webp, "image/webp")!!
        // Only the alpha flag is left in the header; the image and its padding byte stay.
        assertArrayEquals(riff(bytes(webpChunk("VP8X", bytes(0x10, 0, 0, 0, 1, 0, 0, 1, 0, 0)), image)), clean)
    }

    /** [exif] with its rotation alone, without JPEG's marker. */
    private val rotationAlone = bytes("MM", 0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)

    @Test
    fun aWebpKeepsItsRotation() {
        val image = webpChunk("VP8L", bytes("DATA"))
        val expected = riff(bytes(webpChunk("VP8X", bytes(0x08, 0, 0, 0, 1, 0, 0, 1, 0, 0)), image, webpChunk("EXIF", rotationAlone)))
        for (written in listOf(exif, exif.copyOfRange(6, exif.size))) {
            val webp = riff(bytes(webpChunk("VP8X", bytes(0x08 or 0x04, 0, 0, 0, 1, 0, 0, 1, 0, 0)), image, webpChunk("EXIF", written)))
            assertArrayEquals(expected, PictureCleaner.clean(webp, "image/webp"))
        }
    }

    @Test
    fun aPngKeepsItsRotation() {
        val header = pngChunk("IHDR", ByteArray(13))
        val image = pngChunk("IDAT", bytes("IMAGEDATA"))
        val end = pngChunk("IEND", ByteArray(0))
        val clean = PictureCleaner.clean(bytes(pngSignature, header, pngChunk("eXIf", exif.copyOfRange(6, exif.size)), image, end), "image/png")!!
        val checked = bytes("eXIf", rotationAlone)
        val crc = CRC32().apply { update(checked) }.value.toInt()
        val rotation = bytes(0, 0, 0, rotationAlone.size, checked, crc ushr 24, crc ushr 16, crc ushr 8, crc)
        assertArrayEquals(bytes(pngSignature, header, rotation, image, end), clean)
    }

    /** Its offset is past what an Int holds. */
    @Test
    fun anOffsetThatLeadsNowhereIsNoRotation() {
        val broken = jpegSegment(0xE1, bytes("Exif", 0, 0, "MM", 0, 42, 0x7F, 0xFF, 0xFF, 0xFF, "SECRET"))
        assertArrayEquals(bytes(0xFF, 0xD8, quantization, scan), PictureCleaner.clean(bytes(0xFF, 0xD8, broken, quantization, scan), "image/jpeg"))
    }

    private val gifStart = bytes("GIF89a", 1, 0, 1, 0, 0x80, 0, 0, 0, 0, 0, 255, 255, 255)
    private val gifFrame = bytes(0x21, 0xF9, 4, 0, 10, 0, 0, 0, 0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x44, 0x01, 0)

    @Test
    fun aGifKeepsItsLoopButLosesCommentsAndXmp() {
        val loop = bytes(0x21, 0xFF, 11, "NETSCAPE2.0", 3, 1, 0, 0, 0)
        val gif = bytes(
            gifStart,
            loop,
            bytes(0x21, 0xFE, 6, "SECRET", 0),
            bytes(0x21, 0xFF, 11, "XMP DataXMP", 6, "SECRET", 0),
            gifFrame,
            0x3B,
        )
        assertArrayEquals(bytes(gifStart, loop, gifFrame, 0x3B), PictureCleaner.clean(gif, "image/gif"))
    }

    // Content Credentials (C2PA) can say which app or AI made a picture, and who.

    @Test
    fun aPngLosesItsContentCredentials() {
        val header = pngChunk("IHDR", ByteArray(13))
        val image = bytes(pngChunk("IDAT", bytes("IMAGEDATA")), pngChunk("IEND", ByteArray(0)))
        val credentials = pngChunk("caBX", bytes("jumb SECRET"))
        assertCleaned(bytes(pngSignature, header, image), bytes(pngSignature, header, credentials, image), "image/png")
    }

    @Test
    fun aWebpLosesItsContentCredentials() {
        val image = webpChunk("VP8L", bytes("DATA"))
        assertCleaned(riff(image), riff(bytes(image, webpChunk("C2PA", bytes("jumb SECRET")))), "image/webp")
    }

    @Test
    fun aGifLosesItsContentCredentials() {
        val credentials = bytes(0x21, 0xFF, 11, "C2PA_GIF", 1, 0, 0, 11, "jumb SECRET", 0)
        assertCleaned(bytes(gifStart, gifFrame, 0x3B), bytes(gifStart, credentials, gifFrame, 0x3B), "image/gif")
    }

    private fun assertCleaned(expected: ByteArray, picture: ByteArray, type: String) =
        assertArrayEquals(type, expected, PictureCleaner.clean(picture, type))

    @Test
    fun aPngKeepsWhatDrawsItAndLosesTheRest() {
        fun chunks(vararg kinds: String) = bytes(*kinds.map { pngChunk(it, bytes("data of $it")) }.toTypedArray())
        val start = chunks("IHDR", "cICP", "mDCV", "cLLI", "iCCP", "sRGB", "gAMA", "cHRM", "sBIT", "acTL")
        val image = chunks("PLTE", "tRNS", "bKGD", "pHYs", "fcTL", "IDAT", "fcTL", "fdAT")
        // Apple's screenshots and Android's nine-patches have chunks of their own.
        val dropped = chunks("iDOT", "npTc", "zTXt", "prVt", "sPLT")
        // A capital first letter means that nobody can draw the picture without this chunk.
        val needed = chunks("CgBI")
        val end = chunks("IEND")
        assertCleaned(bytes(pngSignature, needed, start, image, end), bytes(pngSignature, needed, start, dropped, image, dropped, end), "image/png")
    }

    @Test
    fun aMovingWebpKeepsItsFramesAndColours() {
        val flags = 0x20 or 0x10 or 0x02
        val body = bytes(webpChunk("ICCP", bytes("colours")), webpChunk("ANIM", ByteArray(6)), webpChunk("ANMF", bytes("ONE")), webpChunk("ANMF", bytes("TWO!")))
        fun header(flags: Int) = webpChunk("VP8X", bytes(flags, 0, 0, 0, 1, 0, 0, 1, 0, 0))
        val still = bytes(webpChunk("ALPH", bytes("SEE-THROUGH")), webpChunk("VP8 ", bytes("DATA")))
        val unknown = webpChunk("mine", bytes("SECRET"))
        assertCleaned(riff(bytes(header(flags), body)), riff(bytes(header(flags or 0x04), unknown, body, webpChunk("XMP ", bytes("SECRET")), unknown)), "image/webp")
        assertCleaned(riff(bytes(header(0x10), still)), riff(bytes(header(0x10), unknown, still, unknown)), "image/webp")
    }

    @Test
    fun aGifKeepsItsLoopAndColoursAndLosesOtherExtensions() {
        fun application(name: String, data: String) = bytes(0x21, 0xFF, 11, name, data.length, data, 0)
        val kept = bytes(application("NETSCAPE2.0", "loop"), application("ANIMEXTS1.0", "loop"), application("ICCRGBG1012", "colours"))
        // ImageMagick writes IPTC, with the photographer's name, and Photoshop's data this way.
        val dropped = bytes(application("MGKIPTC0000", "SECRET"), application("MGK8BIM0000", "SECRET"), application("ImageMagick", "gamma"))
        val text = bytes(0x21, 0x01, 12, ByteArray(12), 6, "SECRET", 0)
        val unknown = bytes(0x21, 0x77, 6, "SECRET", 0)
        assertCleaned(
            bytes(gifStart, kept, gifFrame, gifFrame, 0x3B),
            bytes(gifStart, kept, dropped, gifFrame, text, unknown, gifFrame, 0x3B),
            "image/gif",
        )
    }

    @Test
    fun theFormatComesFromThePictureItself() {
        assertEquals("image/jpeg", PictureCleaner.typeOf(bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("image/png", PictureCleaner.typeOf(bytes(pngSignature, 0)))
        assertEquals("image/webp", PictureCleaner.typeOf(riff(ByteArray(0))))
        assertEquals("image/gif", PictureCleaner.typeOf(bytes("GIF87a")))
        // HEIC and the like are drawn anew instead.
        assertNull(PictureCleaner.typeOf(bytes(0, 0, 0, 24, "ftypheic")))
        assertNull(PictureCleaner.clean(bytes(0, 0, 0, 24, "ftypheic"), "image/heic"))
    }

    /** A picture that breaks off is refused, never passed on as it came. */
    @Test(expected = UnreadablePictureException::class)
    fun aBrokenJpegIsRefused() {
        PictureCleaner.clean(bytes(0xFF, 0xD8, 0xFF, 0xE1, 0x40, 0, "SECRET"), "image/jpeg")
    }

    @Test(expected = UnreadablePictureException::class)
    fun aGifWithoutEndIsRefused() {
        PictureCleaner.clean(bytes("GIF89a", 1, 0, 1, 0, 0, 0, 0, 0x21, 0xFE, 6, "SECRET"), "image/gif")
    }

    /** Byte for byte what the version that copied the segments together made of it. */
    @Test
    fun aCleanJpegStaysTheSameToTheByte() {
        val plain = bytes(0xFF, 0xD8, jfif, quantization, scan)
        assertArrayEquals(plain, PictureCleaner.clean(plain, "image/jpeg"))
        val profile = jpegSegment(0xE2, bytes("ICC_PROFILE", 0, "colours"))
        val rotation = jpegSegment(0xE1, bytes("Exif", 0, 0, "MM", 0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0))
        val withJfif = bytes(0xFF, 0xD8, jfif, jpegSegment(0xE1, exif), profile, quantization, scan)
        assertArrayEquals(bytes(0xFF, 0xD8, jfif, rotation, profile, quantization, scan), PictureCleaner.clean(withJfif, "image/jpeg"))
        val withoutJfif = bytes(0xFF, 0xD8, jpegSegment(0xE1, exif), profile, quantization, scan)
        assertArrayEquals(bytes(0xFF, 0xD8, rotation, profile, quantization, scan), PictureCleaner.clean(withoutJfif, "image/jpeg"))
    }

    private val pngStart = bytes(0x89, "PNG", 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, "IHDR", ByteArray(13), "CRC.")
    private val pngData = bytes(0, 0, 0, 2, "IDAT", 1, 2, "CRC.")
    private val pngFrames = bytes(0, 0, 0, 8, "acTL", ByteArray(8), "CRC.")

    private fun isAnimated(vararg parts: Any) = PictureCleaner.isAnimatedPng(bytes(*parts).inputStream())

    @Test
    fun aPngWithSeveralFramesIsToldFromAStillOne() {
        val text = bytes(0, 0, 0, 10, "tEXtacTLacTL", 0, 0, "CRC.")
        assertTrue(isAnimated(pngStart, text, pngFrames, pngData))
        assertFalse(isAnimated(pngStart, text, pngData, pngFrames))
        assertFalse(isAnimated("GIF89a, which is no PNG"))
    }

    @Test
    fun aBrokenPngIsNotAnimated() {
        assertFalse(isAnimated(""))
        assertFalse(isAnimated(pngStart))
        assertFalse(isAnimated(pngStart, bytes(0xFF, 0xFF, 0xFF, 0xFF, "tEXt"), pngFrames))
    }
}
