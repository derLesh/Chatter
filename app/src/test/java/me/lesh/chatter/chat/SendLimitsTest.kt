package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SendLimitsTest {
    @Test
    fun charactersAreCountedTheWayAPersonCountsThem() {
        assertEquals(5, SendLimits.length("hallo"))
        // Two UTF-16 units each, one character each.
        assertEquals(3, SendLimits.length("😀😀!"))
    }

    @Test
    fun cuttingKeepsAnEmojiWholeAtTheLimit() {
        val text = "a".repeat(SendLimits.MAX_LENGTH - 1) + "😡😡"
        assertEquals("a".repeat(SendLimits.MAX_LENGTH - 1) + "😡", SendLimits.cut(text))
        assertEquals("short", SendLimits.cut("short"))
    }

    @Test
    fun aWhisperMayBeLongOnlyToSomeoneWhoWhisperedTheUser() {
        fun whisper(outgoing: Boolean) = InboxWhisper("1", "friend", displayName = "Friend", text = "hi", timestamp = 0, outgoing = outgoing)
        assertEquals(500, SendLimits.whisperMaxLength(emptyList()))
        assertEquals(500, SendLimits.whisperMaxLength(listOf(whisper(outgoing = true))))
        assertEquals(10_000, SendLimits.whisperMaxLength(listOf(whisper(outgoing = true), whisper(outgoing = false))))
        assertEquals(400, SendLimits.counterFrom(500))
        assertEquals(8_000, SendLimits.counterFrom(10_000))
    }

    @Test
    fun slowModeHoldsBackViewersOnly() {
        val slow = RoomState(slow = 30)
        assertEquals(30, SendLimits.slowSeconds(slow, ChatRole.Viewer))
        assertEquals("before USERSTATE the user is nobody special", 30, SendLimits.slowSeconds(slow, null))
        assertEquals(0, SendLimits.slowSeconds(slow, ChatRole.Vip))
        assertEquals(0, SendLimits.slowSeconds(slow, ChatRole.Moderator))
        assertEquals(0, SendLimits.slowSeconds(RoomState(), ChatRole.Viewer))
        assertEquals(0, SendLimits.slowSeconds(null, ChatRole.Viewer))
    }

    @Test
    fun slowWaitRunsOutFromFullToNothing() {
        val wait = SlowWait(from = 10_000, until = 40_000)
        assertEquals(1f, wait.shareLeft(10_000), 0f)
        assertEquals(0.5f, wait.shareLeft(25_000), 0f)
        assertEquals(0f, wait.shareLeft(40_000), 0f)
        assertEquals("a clock behind the send time shows it full", 1f, wait.shareLeft(5_000), 0f)
        assertEquals(30, wait.secondsLeft(10_000))
        assertEquals("the last second shows as one", 1, wait.secondsLeft(39_999))
        assertEquals(0, wait.secondsLeft(45_000))
    }

    @Test
    fun aClockSetBackDoesNotLengthenTheSlowWait() {
        val wait = SlowWait(from = 3_600_000, until = 3_630_000)
        assertEquals(0, wait.secondsLeft(31_000))
    }

    @Test
    fun subscriberOnlyChatIsNamedToThoseWhoAreNot() {
        val subs = RoomState(subsOnly = true)
        assertEquals(ChatRestriction.SubsOnly, SendLimits.restriction(subs, ChatRole.Viewer, subscribed = false))
        assertNull(SendLimits.restriction(subs, ChatRole.Viewer, subscribed = true))
        assertNull(SendLimits.restriction(subs, ChatRole.Vip, subscribed = false))
    }

    @Test
    fun followersOnlyIsNamedEvenForZeroMinutes() {
        assertEquals(ChatRestriction.FollowersOnly, SendLimits.restriction(RoomState(followersOnly = 0), ChatRole.Viewer, false))
        assertEquals(ChatRestriction.FollowersOnly, SendLimits.restriction(RoomState(followersOnly = 10), null, false))
        assertNull(SendLimits.restriction(RoomState(followersOnly = -1), ChatRole.Viewer, false))
        assertNull(SendLimits.restriction(RoomState(followersOnly = 10), ChatRole.Moderator, false))
    }

    @Test
    fun emoteOnlyLetsOnlyModeratorsPast() {
        val emotes = RoomState(emoteOnly = true)
        assertEquals(ChatRestriction.EmoteOnly, SendLimits.restriction(emotes, ChatRole.Vip, true))
        assertNull(SendLimits.restriction(emotes, ChatRole.Moderator, false))
        assertNull(SendLimits.restriction(emotes, ChatRole.Broadcaster, false))
    }

    @Test
    fun theHardestModeIsTheOneNamed() {
        val all = RoomState(subsOnly = true, followersOnly = 0, emoteOnly = true)
        assertEquals(ChatRestriction.SubsOnly, SendLimits.restriction(all, ChatRole.Viewer, false))
        assertEquals(ChatRestriction.EmoteOnly, SendLimits.restriction(all, ChatRole.Viewer, true))
    }
}
