package me.lesh.chatter.ui.picture

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a finger touches has to be the pixel drawn under it, however the picture is turned, cropped or zoomed. */
class PictureViewTest {
    private val picture = Size(400f, 200f)
    private val viewport = Rect(0f, 100f, 800f, 1700f)

    private fun assertClose(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 0.01f)
        assertEquals(expected.y, actual.y, 0.01f)
    }

    @Test fun theWholePictureFillsTheWidth() {
        val view = PictureView(picture, 0, crop = null, viewport)
        assertEquals(Rect(0f, 700f, 800f, 1100f), view.frame)
        assertClose(Offset(0f, 0f), view.toPicture(Offset(0f, 700f)))
    }

    @Test fun turnedClockwiseTheBottomLeftCornerIsAtTheTopLeft() {
        val view = PictureView(picture, 1, crop = null, viewport)
        assertClose(Offset(0f, 200f), view.toPicture(view.frame.topLeft))
        assertClose(Offset(400f, 0f), view.toPicture(view.frame.bottomRight))
    }

    @Test fun aCropFillsTheViewWithItsPart() {
        val crop = Rect(100f, 50f, 300f, 150f)
        val view = PictureView(picture, 0, crop, viewport)
        assertClose(crop.topLeft, view.toPicture(view.frame.topLeft))
        assertClose(crop.bottomRight, view.toPicture(view.frame.bottomRight))
    }

    @Test fun thereAndBackIsTheSamePoint() {
        for (turns in 0..3) {
            val view = PictureView(picture, turns, Rect(20f, 30f, 260f, 190f), viewport, zoom = 2.5f, pan = Offset(40f, -70f))
            assertClose(Offset(123f, 45f), view.toPicture(view.toScreen(Offset(123f, 45f))))
        }
    }

    @Test fun zoomingKeepsWhatIsBetweenTheFingersThere() {
        val zoom = EditorZoom()
        val focus = Offset(500f, 900f)
        val before = PictureView(picture, 0, null, viewport)
        val under = before.toPicture(focus)
        zoom.change(3f, focus, Offset.Zero, before.frame.size, viewport, spare = 0f)
        assertClose(under, PictureView(picture, 0, null, viewport, zoom.zoom, zoom.pan).toPicture(focus))
    }

    @Test fun zoomedOutAgainThePictureIsCentered() {
        val zoom = EditorZoom()
        val fitted = Size(800f, 400f)
        zoom.change(4f, Offset(100f, 800f), Offset.Zero, fitted, viewport, spare = 64f)
        zoom.change(0.01f, Offset(700f, 900f), Offset(50f, 50f), fitted, viewport, spare = 64f)
        assertEquals(1f, zoom.zoom)
        assertEquals(Offset.Zero, zoom.pan)
    }
}
