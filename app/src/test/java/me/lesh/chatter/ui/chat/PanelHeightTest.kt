package me.lesh.chatter.ui.chat

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class PanelHeightTest {
    /** One pixel per dp, so the numbers read as either. */
    private fun height(keyboard: Int, window: IntSize) = Density(1f).panelHeight(keyboard, window)

    private val upright = IntSize(411, 891)
    private val sideways = IntSize(891, 411)
    private val lowerHalf = IntSize(411, 390)

    @Test
    fun takesTheKeyboardsPlace() {
        assertEquals(290, height(290, upright))
        assertEquals(200, height(200, sideways))
    }

    @Test
    fun aLowKeyboardIsStillAKeyboard() = assertEquals(150, height(150, upright))

    @Test
    fun takesAShareUntilTheKeyboardWasUp() {
        assertEquals(312, height(0, upright))
        assertEquals(206, height(0, sideways))
    }

    @Test
    fun aRestOfTheKeyboardInSplitScreenLeavesRoomForEmotes() {
        assertEquals(195, height(24, lowerHalf))
    }

    /** Saved from split screen by earlier versions. */
    @Test
    fun aRestSavedEarlierDoesNotStay() = assertEquals(312, height(24, upright))

    @Test
    fun aStripOfSuggestionsIsNoKeyboard() = assertEquals(312, height(48, upright))
}
