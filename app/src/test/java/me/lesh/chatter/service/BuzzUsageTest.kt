package me.lesh.chatter.service

import android.os.VibrationAttributes.USAGE_NOTIFICATION
import android.os.VibrationAttributes.USAGE_TOUCH
import org.junit.Assert.assertEquals
import org.junit.Test

class BuzzUsageTest {
    @Test
    fun `a mention vibrates as touch feedback while both vibrations are on`() =
        assertEquals(USAGE_TOUCH, buzzUsage(touchVibration = { 1 }, notificationVibration = { 2 }))

    @Test
    fun `a mention vibrates as a notification while touch vibration is off`() =
        assertEquals(USAGE_NOTIFICATION, buzzUsage(touchVibration = { 0 }, notificationVibration = { 2 }))

    @Test
    fun `a mention does not pass as touch feedback while notification vibration is off`() =
        assertEquals(USAGE_NOTIFICATION, buzzUsage(touchVibration = { 1 }, notificationVibration = { 0 }))

    @Test
    fun `a vibration counts as on when Android does not let it be read`() =
        assertEquals(USAGE_TOUCH, buzzUsage(touchVibration = ::notReadable, notificationVibration = ::notReadable))

    private fun notReadable(): Int = throw SecurityException("not readable")
}
