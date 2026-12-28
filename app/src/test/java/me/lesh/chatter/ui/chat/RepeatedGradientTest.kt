package me.lesh.chatter.ui.chat

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/** A repeating radial paint that does not start in the middle, drawn as one that does. */
class RepeatedGradientTest {
    private val red = Color(1f, 0f, 0f)
    private val blue = Color(0f, 0f, 1f)

    @Test
    fun aGradientFromTheMiddleStaysAsItIs() {
        val stops = listOf(0f, 1f) to listOf(red, blue)
        assertEquals(stops, repeatedFrom(0f, stops.first, stops.second))
        assertEquals(stops, repeatedFrom(2f, stops.first, stops.second))
    }

    @Test
    fun oneThatStartsFurtherOutIsFilledFromTheRoundBefore() {
        val (positions, colors) = repeatedFrom(0.25f, listOf(0f, 1f), listOf(red, blue))
        assertEquals(listOf(0f, 0.25f, 0.25f, 1f), positions)
        assertEquals(listOf(Color(0.25f, 0f, 0.75f), blue, red, Color(0.25f, 0f, 0.75f)), colors)
    }
}
