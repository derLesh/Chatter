package me.lesh.chatter.upload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShrunkSizeTest {
    private fun shrunk(width: Int, height: Int) = PictureShrinker.shrunkSize(width, height)

    @Test
    fun photosAreScaledToTheLongerSide() {
        assertEquals(2560 to 1920, shrunk(4000, 3000))
        assertEquals(1920 to 2560, shrunk(12240, 16320))
    }

    @Test
    fun smallPicturesAreNeverScaledUp() {
        assertEquals(1 to 1, shrunk(1, 1))
        assertEquals(1600 to 1200, shrunk(1600, 1200))
    }

    @Test
    fun screenshotsAndPanoramasKeepAReadableShorterSide() {
        assertEquals(1080 to 2400, shrunk(1080, 2400))
        assertEquals(1440 to 3120, shrunk(1440, 3120))
        assertEquals(1080 to 12000, shrunk(1080, 12000))
        assertEquals(5760 to 1440, shrunk(12000, 3000))
    }

    @Test
    fun veryLongPicturesStayInMemory() {
        val (width, height) = shrunk(1440, 60000)
        assertTrue(width.toLong() * height <= 25_100_000)
        assertEquals(60000 / 1440f, height / width.toFloat(), 0.05f)
    }
}
