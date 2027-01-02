package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunityGiftsTest {
    private val gifts = CommunityGifts()

    private fun line(gift: CommunityGift?, channel: String = "forsen") =
        ChatItem(id = "$gift", channel = channel, kind = MessageKind.UserNotice, timestamp = 0, communityGift = gift)

    private fun covered(id: String, recipient: String?, channel: String = "forsen") =
        gifts.isCovered(line(CommunityGift(id, recipient), channel), login = "lukas")

    @Test
    fun theWholeGiftStaysAndItsPeopleAreCovered() {
        assertFalse(covered("7", recipient = null))
        assertTrue(covered("7", "someone"))
        assertTrue(covered("7", "other"))
    }

    @Test
    fun aGiftToTheUserAlwaysStays() {
        covered("7", recipient = null)
        assertFalse(covered("7", "Lukas"))
    }

    @Test
    fun peopleOfAGiftThatWasNotAnnouncedStay() {
        covered("7", recipient = null)
        assertFalse(covered("8", "someone"))
        assertFalse("announced in another channel only", covered("7", "someone", channel = "xqc"))
        assertFalse("a gift to one chosen person", gifts.isCovered(line(gift = null), login = "lukas"))
    }

    @Test
    fun everyNameStaysInTheUsersOwnChannel() {
        covered("7", recipient = null, channel = "lukas")
        assertFalse(covered("7", "someone", channel = "lukas"))
    }

    @Test
    fun aClosedChannelStartsAnew() {
        covered("7", recipient = null)
        covered("7", recipient = null, channel = "xqc")
        gifts.forget("forsen")
        assertFalse("its history may lack the first line", covered("7", "someone"))
        assertTrue(covered("7", "someone", channel = "xqc"))
    }

    @Test
    fun giftsOfBusyChannelsAtOnceAreAllRemembered() {
        (1..100).forEach { covered("$it", recipient = null) }
        assertEquals(100, (1..100).count { covered("$it", "someone") })
    }
}
