package me.lesh.chatter.upload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How far a picture that has to be drawn anew is shrunk, so that it fits into memory. */
class DrawnPictureSizeTest {
    @Test
    fun ordinaryPhotosStayWhole() {
        assertEquals(1, ImageUploader.sampleSizeFor(4032, 3024))
        assertEquals(1, ImageUploader.sampleSizeFor(5712, 4284))
        assertEquals(1, ImageUploader.sampleSizeFor(1, 1))
    }

    @Test
    fun hugePhotosShrinkUnderTheLimitAndKeepTheirShape() {
        for ((width, height) in listOf(8064 to 6048, 6048 to 8064, 16_320 to 12_240, 30_000 to 2_000, 65_000 to 65_000)) {
            val size = ImageUploader.sampleSizeFor(width, height)
            val drawnWidth = width / size
            val drawnHeight = height / size
            assertTrue("$width x $height", drawnWidth.toLong() * drawnHeight <= 25_000_000)
            assertTrue("no smaller than needed", (width / (size - 1)).toLong() * (height / (size - 1)) > 25_000_000)
            assertEquals(width.toDouble() / height, drawnWidth.toDouble() / drawnHeight, 0.02 * width / height)
        }
    }
}
