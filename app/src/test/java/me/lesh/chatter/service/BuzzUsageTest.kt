package me.lesh.chatter.service

import android.os.VibrationAttributes.USAGE_NOTIFICATION
import android.os.VibrationAttributes.USAGE_TOUCH
import org.junit.Assert.assertEquals
import org.junit.Test

class BuzzUsageTest {
    @Test
    fun `a mention vibrates as touch feedback while touch vibration is on`() =
        assertEquals(USAGE_TOUCH, buzzUsage { 1 })

    @Test
    fun `a mention vibrates as a notification while touch vibration is off`() =
        assertEquals(USAGE_NOTIFICATION, buzzUsage { 0 })

    @Test
    fun `touch vibration counts as on when Android does not let it be read`() =
        assertEquals(USAGE_TOUCH, buzzUsage { throw SecurityException("not readable") })
}
