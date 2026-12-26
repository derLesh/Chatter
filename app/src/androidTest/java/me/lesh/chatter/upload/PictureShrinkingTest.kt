package me.lesh.chatter.upload

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.os.Build
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.random.Random

/** What an upload site gets while pictures are shrunk. The site is a fake; nothing leaves the phone. */
@RunWith(AndroidJUnit4::class)
class PictureShrinkingTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File(context.cacheDir, "shrinking-test").apply { deleteRecursively() }
    private var sentType: String? = null
    private var sent = ByteArray(0)
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val part = (chain.request().body as MultipartBody).parts.last()
        sentType = part.body.contentType().toString()
        sent = Buffer().also(part.body::writeTo).readByteArray()
        assertEquals(part.body.contentLength(), sent.size.toLong())
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body("https://example.org/a".toResponseBody("text/plain".toMediaType())).build()
    }.build()
    private val files = ImageUploader(http, context.contentResolver, dir, File(dir, "camera"), "none")
    private val site = UploadTarget.of(PresetUploader.Nuuls, null)!!

    @After fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun upload(picture: Picture, shrink: Boolean = true): Bitmap {
        val progress = mutableListOf<Float>()
        runBlocking { files.upload(picture, site, shrink, progress::add) }
        assertEquals(1f, progress.last())
        return read(sent)
    }

    private fun read(bytes: ByteArray): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }

    private fun Bitmap.stored(format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): Picture =
        files.store(if (format == Bitmap.CompressFormat.PNG) "image/png" else "image/jpeg") { compress(format, 100, it) }

    /** Noise, which keeps the file large, over one [color] per quarter: upper left and right, then the lower two. */
    private fun quarters(width: Int, height: Int, vararg color: Int): Bitmap {
        val random = Random(1)
        val pixels = IntArray(width * height) {
            val base = color[(if (it % width < width / 2) 0 else 1) + (if (it / width < height / 2) 0 else 2)]
            val noise = random.nextInt(40)
            Color.argb(Color.alpha(base), abs(Color.red(base) - noise), abs(Color.green(base) - noise), abs(Color.blue(base) - noise))
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /** The strongest color in the middle of each quarter, in the order of [quarters]. */
    private fun Bitmap.quarterColors(): String = listOf(1 to 1, 3 to 1, 1 to 3, 3 to 3).joinToString("") { (x, y) ->
        val pixel = getPixel(width * x / 4, height * y / 4)
        val (red, green, blue) = listOf(Color.red(pixel) > 128, Color.green(pixel) > 128, Color.blue(pixel) > 128)
        if (red && green) "Y" else if (red) "R" else if (green) "G" else if (blue) "B" else "-"
    }

    @Test fun aPhotoComesOutUprightHoweverItWasTaken() {
        val photo = quarters(2700, 1800, Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).stored()
        val upright = mapOf(1 to "RGBY", 2 to "GRYB", 3 to "YBGR", 4 to "BYRG", 5 to "RBGY", 6 to "BRYG", 7 to "YGBR", 8 to "GYRB")
        for ((orientation, colors) in upright) {
            ExifInterface(photo.file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "52/1,30/1,0/1")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                saveAttributes()
            }
            val result = upload(photo)
            assertEquals("Orientation $orientation", colors, result.quarterColors())
            assertEquals(if (orientation < 5) 2560 to 1707 else 1707 to 2560, result.width to result.height)
            assertEquals("image/jpeg", sentType)
            assertTrue(sent.size < photo.file.length() / 2)
            val exif = ExifInterface(ByteArrayInputStream(sent))
            assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
            assertEquals(0, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0))
        }
    }

    @Test fun seeThroughPartsStaySeeThrough() {
        val picture = quarters(2700, 2700, Color.TRANSPARENT, Color.GREEN, Color.BLUE, Color.YELLOW).stored(Bitmap.CompressFormat.PNG)
        val result = upload(picture)
        assertEquals("image/png", sentType)
        assertEquals(2560, result.width)
        assertEquals(0, Color.alpha(result.getPixel(600, 600)))
        assertEquals(255, Color.alpha(result.getPixel(1900, 1900)))
    }

    @Test fun aPictureThatWouldHardlyGetSmallerGoesOutAsItIs() {
        val random = Random(1)
        // One see-through pixel keeps it a PNG, which noise cannot make smaller.
        val picture = Bitmap.createBitmap(IntArray(800 * 800) { if (it == 0) 0 else random.nextInt() or (0xFF shl 24) }, 800, 800, Bitmap.Config.ARGB_8888)
            .stored(Bitmap.CompressFormat.PNG)
        upload(picture)
        assertArrayEquals(picture.file.readBytes(), sent)
        assertEquals("image/png", sentType)
    }

    @Test fun withTheSettingOffAPhotoGoesOutAsItIs() {
        val photo = quarters(2700, 1800, Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).stored()
        upload(photo, shrink = false)
        assertArrayEquals(photo.file.readBytes(), sent)
    }

    @Test fun whatIsNoPictureGoesOutAsItIs() {
        val broken = files.store("image/heic") { it.write(ByteArray(900_000) { i -> i.toByte() }) }
        runBlocking { files.upload(broken, site, shrink = true) {} }
        assertArrayEquals(broken.file.readBytes(), sent)
        assertEquals("image/heic", sentType)
    }

    private fun shrink(bytes: ByteArray) = runBlocking {
        PictureShrinker.shrink(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), { ByteArrayInputStream(bytes) }, ImageUploader.MAX_BYTES)
    }

    @Test fun animatedPicturesAreLeftAlone() {
        listOf(ANIMATED_GIF, ANIMATED_WEBP, ANIMATED_PNG).forEach { assertNull(shrink(Base64.decode(it, Base64.DEFAULT))) }
    }

    @Test fun wideColorsStayWhatTheyWere() {
        val p3 = Bitmap.createBitmap(3000, 2000, Bitmap.Config.ARGB_8888, false, ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
        p3.eraseColor(Color.pack(0.8f, 0.4f, 0.3f, 1f, ColorSpace.get(ColorSpace.Named.DISPLAY_P3)))
        val original = p3.stored().file.readBytes()
        val before = read(original).getPixel(100, 100)
        val after = read(shrink(original)!!.bytes).getPixel(100, 100)
        assertSimilar(before, after)
    }

    /** The way Android reads some AVIF and 16-bit PNG files. */
    @Test fun aPictureReadWithMoreBitsPerColorKeepsItsColors() {
        val deep = Bitmap.createBitmap(3000, 2000, Bitmap.Config.RGBA_F16).apply { eraseColor(Color.rgb(200, 120, 60)) }
        val original = deep.stored(Bitmap.CompressFormat.PNG).file.readBytes()
        assertEquals(Bitmap.Config.RGBA_F16, read(original).config)
        assertSimilar(Color.rgb(200, 120, 60), read(shrink(original)!!.bytes).getPixel(100, 100))
    }

    @Test fun anUltraHdrPhotoKeepsItsColorsWithoutTheBrightnessMap() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        val photo = Bitmap.createBitmap(3000, 2000, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 120, 60)) }
        photo.gainmap = Gainmap(Bitmap.createBitmap(750, 500, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) })
        val original = photo.stored().file.readBytes()
        assertTrue(read(original).hasGainmap())
        val result = read(shrink(original)!!.bytes)
        assertFalse(result.hasGainmap())
        assertSimilar(Color.rgb(200, 120, 60), result.getPixel(100, 100))
    }

    private fun assertSimilar(expected: Int, actual: Int) {
        val message = "${Integer.toHexString(actual)} for ${Integer.toHexString(expected)}"
        assertTrue(message, abs(Color.red(expected) - Color.red(actual)) <= 3)
        assertTrue(message, abs(Color.green(expected) - Color.green(actual)) <= 3)
        assertTrue(message, abs(Color.blue(expected) - Color.blue(actual)) <= 3)
    }

    @Test fun aPhotoTooLargeForTheSitesComesInSmaller() = runBlocking {
        val bitmap = quarters(3000, 2250, Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        fun photo() = files.photoTarget().apply {
            outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
                // What follows the end of a JPEG is not looked at, but counts for its size.
                it.write(ByteArray(ImageUploader.MAX_BYTES))
            }
        }
        val refused = photo()
        val failure = runCatching { files.copyPhoto(refused, removeInfo = true, shrinkTooLarge = false) }.exceptionOrNull()
        assertTrue("$failure", failure is PictureTooLargeException)
        assertFalse(refused.exists())
        assertEquals(0, files.size() - File(dir, "camera").length())

        val taken = photo()
        val picture = files.copyPhoto(taken, removeInfo = true, shrinkTooLarge = true)
        assertFalse(taken.exists())
        assertEquals("image/jpeg", picture.type)
        assertEquals(2560 to 1920, read(picture.file.readBytes()).let { it.width to it.height })
        // At the upload it is found small enough and not written a second time.
        files.upload(picture, site, shrink = true) {}
        assertArrayEquals(picture.file.readBytes(), sent)
    }

    private companion object {
        // Two frames, red and blue.
        const val ANIMATED_GIF =
            "R0lGODlhKAAeAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQACgAAACwAAAAAKAAeAAAIOgABCBxIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyBDihxJsqTJkyhTqlzJsqXLlzAxBgQAIfkEAQoAAQAsAAAAACgAHgCBAAD/AAAAAAAAAAAACDoAAQgcSLCgwYMIEypcyLChw4cQI0qcSLGixYsYM2rcyLGjx48gQ4ocSbKkyZMoU6pcybKly5cwMQYEADs="
        const val ANIMATED_WEBP =
            "UklGRu4AAABXRUJQVlA4WAoAAAACAAAAJwAAHQAAQU5JTQYAAAAAAAAAAABBTk1GYgAAAAAAAAAAACcAAB0AAGQAAAJWUDggSgAAANADAJ0BKigAHgA+bTaXSKQjIiElaACADYlnAND6gH4AArRcgxcMAAD+8JtD/+QXLC65Gv/8gP+QH/ID/+QH/5a0L0/y0YcUAAAAQU5NRlgAAAAAAAAAAAAnAAAdAABkAAAAVlA4IEAAAAD0AgCdASooAB4APm0ukUiCVgAA2JZwB2AATE+hbBkiAAD++R3b//5Af/5Af/5Af/yA//4hd7Ic//IZaf8hgAAA"
        const val ANIMATED_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAACgAAAAeCAIAAADRv8uKAAAACGFjVEwAAAACAAAAAPONk3AAAAAaZmNUTAAAAAAAAAAoAAAAHgAAAAAAAAAAAGQD6AAAW1PU1gAAAClJREFUeJztzTEBAAAIAyC1f2et4LcHCtBbGRN6xWKxWCwWi8VisVj8cNdGATsAbQ9qAAAAGmZjVEwAAAABAAAAKAAAAB4AAAAAAAAAAABkA+gAAMAgPgIAAAAuZmRBVAAAAAJ4nO3NMQEAAAgDoGn/zlrBzwcKUMnkQ7+sYrFYLBaLxWKxWCw+WdVIATtrYkiKAAAAAElFTkSuQmCC"
    }
}
