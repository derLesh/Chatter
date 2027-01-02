package me.lesh.chatter.ui.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MinutesLiveTest {
    private val start = 1_798_567_200_000

    @Test
    fun countsWholeMinutes() {
        assertEquals(1, minutesLive(start, now = start + 60_000))
        assertEquals(134, minutesLive(start, now = start + 134 * 60_000L + 59_999))
        assertEquals("a stream over a day long", 1_500, minutesLive(start, now = start + 1_500 * 60_000L))
    }

    @Test
    fun saysNothingInTheFirstMinuteOrOnAPhoneWhoseClockIsBehind() {
        assertNull(minutesLive(start, now = start + 59_999))
        assertNull(minutesLive(start, now = start - 600_000))
    }
}
