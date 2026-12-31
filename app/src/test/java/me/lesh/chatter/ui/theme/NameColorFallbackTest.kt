package me.lesh.chatter.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameColorFallbackTest {
    /** Its hash is Int.MIN_VALUE, whose absolute value is still negative. */
    @Test
    fun aLoginWhoseHashIsTheSmallestIntStillGetsAColor() {
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        assertTrue(fallbackColorIndex("polygenelubricants", 15) in 0 until 15)
    }
}
