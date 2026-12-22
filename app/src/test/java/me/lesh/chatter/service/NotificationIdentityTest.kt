package me.lesh.chatter.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NotificationIdentityTest {
    @Test
    fun mentionTagsDistinguishChannelsWhoseHashesCollide() {
        assertEquals("aaan".hashCode(), "aac0".hashCode())
        assertNotEquals(ChatNotifier.mentionTag("aaan"), ChatNotifier.mentionTag("aac0"))
    }
}
