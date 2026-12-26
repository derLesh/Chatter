package me.lesh.chatter.upload

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.net.PictureMemory
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/** Reads back the files the editor writes: what was hidden in it must be gone from them. */
@RunWith(AndroidJUnit4::class)
class PictureRendererTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File(context.cacheDir, "renderer-test").apply { deleteRecursively() }
    private val files = ImageUploader(OkHttpClient(), context.contentResolver, dir, File(dir, "camera"), "none")
    private val renderer = PictureRenderer(files, PictureMemory(phoneMemory = 0))

    @After fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun picture(width: Int, height: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG, color: (Int, Int) -> Int): Picture {
        val pixels = IntArray(width * height) { color(it % width, it / width) }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val type = if (format == Bitmap.CompressFormat.PNG) "image/png" else "image/jpeg"
        return files.store(type) { bitmap.compress(format, 100, it) }
    }

    private fun noise(width: Int, height: Int): Picture {
        val random = Random(1)
        return picture(width, height) { _, _ -> Color.rgb(random.nextInt(1, 256), random.nextInt(256), random.nextInt(256)) }
    }

    private suspend fun drawn(original: Picture, edit: PictureEdit): Picture = renderer.draw(original, renderer.open(original), edit)

    private fun Picture.read(): Bitmap = BitmapFactory.decodeFile(file.path)

    private fun Bitmap.colors(): Set<Int> = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.toSet()

    private fun line(from: Offset, to: Offset, width: Float, color: Int?) = Stroke(listOf(from, to), width, color)

    @Test fun aStrokeThinnerThanAPixelHidesWhatItTouches() = runBlocking {
        val edit = PictureEdit(listOf(line(Offset(100f, 200.9f), Offset(400f, 200.9f), width = 0.5f, color = Color.BLACK)))
        val result = drawn(noise(512, 512), edit).read()
        for (x in 100..400) for (y in 200..201) assertEquals("$x, $y", Color.BLACK, result.getPixel(x, y))
    }

    @Test fun aTinyPictureIsPixelatedToo() = runBlocking {
        val result = drawn(noise(28, 28), PictureEdit(listOf(line(Offset(0f, 14f), Offset(28f, 14f), width = 60f, color = null)))).read()
        assertTrue("${result.colors().size} colors are left", result.colors().size <= 4)
    }

    @Test fun pixelatingOverALineDoesNotBringBackWhatItHides() = runBlocking {
        val hiding = line(Offset(0f, 100f), Offset(200f, 100f), width = 300f, color = Color.BLACK)
        val result = drawn(noise(200, 200), PictureEdit(listOf(hiding, hiding.copy(color = null)))).read()
        assertEquals(setOf(Color.BLACK), result.colors())
    }

    @Test fun aTurnedPictureIsCroppedToThePartThatWasPicked() = runBlocking {
        val original = picture(400, 200) { x, y -> if (x in 100 until 300 && y in 50 until 100) Color.GREEN else Color.RED }
        val result = drawn(original, PictureEdit(crop = Rect(100f, 50f, 300f, 100f), quarterTurns = 1)).read()
        assertEquals(50 to 200, result.width to result.height)
        assertEquals(setOf(Color.GREEN), result.colors())
    }

    @Test fun aNarrowPictureKeepsItsShape() = runBlocking {
        val original = noise(3, 4200)
        val upright = drawn(original, PictureEdit(listOf(line(Offset.Zero, Offset(1f, 1f), 1f, Color.RED)))).read()
        assertEquals(3 to 4096, upright.width to upright.height)
        val turned = drawn(original, PictureEdit(quarterTurns = 1)).read()
        assertEquals(4096 to 3, turned.width to turned.height)
    }

    @Test fun aPhotoComesOutUprightAndWithoutItsPlace() = runBlocking {
        val photo = picture(300, 200, Bitmap.CompressFormat.JPEG) { x, _ -> if (x < 150) Color.RED else Color.BLUE }
        ExifInterface(photo.file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "52/1,30/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            saveAttributes()
        }
        val result = drawn(photo, PictureEdit(crop = Rect(0f, 0f, 200f, 150f)))
        val exif = ExifInterface(result.file.path)
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertEquals(ExifInterface.ORIENTATION_UNDEFINED, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED))
        val pixels = result.read()
        assertEquals(200 to 150, pixels.width to pixels.height)
        val middle = pixels.getPixel(100, 75)
        assertTrue("The upper half is red", Color.red(middle) > 200 && Color.blue(middle) < 60)
    }

    @Test fun aSaveCancelledWhileItWritesLeavesNoFile() = runBlocking {
        val original = noise(2000, 2000)
        val open = renderer.open(original)
        val job = launch(Dispatchers.Default) { renderer.draw(original, open, PictureEdit(quarterTurns = 1)) }
        while (dir.listFiles()!!.size < 2) delay(1)
        job.cancelAndJoin()
        assertEquals(listOf(original.file), dir.listFiles()!!.toList())
    }
}
