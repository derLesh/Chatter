package me.lesh.chatter.util

import org.junit.Assert.assertEquals
import org.junit.Test

class DurationTextTest {
    @Test
    fun hoursShowOnlyWhereThereAreAny() {
        assertEquals("0:07", durationText(7))
        assertEquals("3:33", durationText(213))
        assertEquals("1:02:03", durationText(3723))
    }
}
