package me.lesh.chatter.chat

import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.eventsub.HoldStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoModQueueTest {
    private val emotes = object : EmoteSource {
        override fun lookup(channelId: String?, word: String) = null
        override fun lookupOwnTwitch(channelId: String?, word: String) = null
    }
    private val rooms = Rooms().apply {
        setId("forsen", "1")
        onUserState("forsen", mapOf("badges" to "moderator/1"))
        setId("xqc", "2")
    }
    private var clock = 1_000_000L
    private val queue = AutoModQueue(MessageBuilder(emotes, { _, _, _ -> emptyList() }), rooms, now = { clock })

    private fun held(id: String, channelId: String = "1", at: Long = clock) = EventSubEvent.AutoModHeld(
        channelId = channelId, messageId = id, userId = "9", login = "viewer", displayName = "Viewer",
        text = "some text", fragments = emptyList(), reason = HoldReason.BlockedTerm, heldAt = at,
    )

    private fun shown() = queue.held.value["forsen"].orEmpty().map { it.item.id }

    @Test
    fun onlyChannelsTheUserModeratesQueue() {
        queue.onHeld(held("a"), owner = "me")
        queue.onHeld(held("b", channelId = "2"), owner = "me")
        assertEquals(listOf("a"), shown())
        assertTrue("xqc" !in queue.held.value)
    }

    @Test
    fun aDecisionTwitchDidNotTakeComesBack() {
        queue.onHeld(held("a"), owner = "me")
        val a = queue.held.value.getValue("forsen").single()
        queue.decide(a)
        assertEquals(emptyList<String>(), shown())
        queue.putBack(a)
        assertEquals(listOf("a"), shown())
    }

    @Test
    fun aSecondTapDecidesNothing() {
        queue.onHeld(held("a"), owner = "me")
        val a = queue.held.value.getValue("forsen").single()
        assertTrue(queue.decide(a))
        assertFalse(queue.decide(a))
    }

    @Test
    fun oneAnotherModDecidedStaysGone() {
        queue.onHeld(held("a"), owner = "me")
        val a = queue.held.value.getValue("forsen").single()
        queue.decide(a)
        queue.onResolved(EventSubEvent.AutoModResolved("1", "a", HoldStatus.Approved, moderator = "Other"))
        queue.putBack(a)
        assertEquals(emptyList<String>(), shown())
    }

    @Test
    fun anExpiredOneIsNotPutBack() {
        queue.onHeld(held("a"), owner = "me")
        val a = queue.held.value.getValue("forsen").single()
        queue.decide(a)
        clock += AutoModQueue.LIFETIME_MS
        queue.putBack(a)
        assertEquals(emptyList<String>(), shown())
    }

    @Test
    fun holdsWhoseEndWasLostExpire() {
        queue.onHeld(held("a"), owner = "me")
        clock += AutoModQueue.LIFETIME_MS - 1
        queue.onHeld(held("b"), owner = "me")
        queue.dropExpired()
        assertEquals(listOf("a", "b"), shown())
        clock += 1
        queue.dropExpired()
        assertEquals(listOf("b"), shown())
    }
}
