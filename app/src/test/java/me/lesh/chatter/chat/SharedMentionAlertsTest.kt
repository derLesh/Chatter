package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * c2 and c3 share their chats, so Twitch sends each message once per channel, in either order. The
 * user wants no alerts from c2, but does from c3.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedMentionAlertsTest : JoinGapSetup() {
    private fun sayShared(vararg inOrder: String) = inOrder.forEach { channel ->
        transmit(
            channel,
            "@id=$channel-copy;tmi-sent-ts=${phoneTime()};user-id=5;room-id=${names.indexOf(channel)};" +
                "source-room-id=1;source-id=original :a!a@a PRIVMSG #$channel :hello me",
        )
        pass(100)
    }

    private fun alertsOff(channel: String) {
        scope.launch { channels.setNotify(channel, false) }
        scope.runCurrent()
    }

    private fun open() {
        openApp()
        pass(3_000)
    }

    @Test
    fun aMentionNotifiesWhenTheQuietChannelsCopyComesFirst() {
        open()
        alertsOff("c2")
        sayShared("c2", "c3")
        assertEquals(listOf("c3-copy"), notified)
    }

    @Test
    fun aMentionNotifiesWhenTheOtherCopyComesFirst() {
        open()
        alertsOff("c2")
        sayShared("c3", "c2")
        assertEquals(listOf("c3-copy"), notified)
    }

    @Test
    fun aRuleThatSilencesOneChannelLeavesTheOtherLoud() {
        rules.value = listOf(ChatRule(id = "1", pattern = "hello", action = RuleAction.Silence, channel = "c2"))
        open()
        sayShared("c2", "c3")
        assertEquals(listOf("c3-copy"), notified)
    }

    @Test
    fun aRuleThatUnmentionsInOneChannelLeavesTheOtherLoud() {
        rules.value = listOf(ChatRule(id = "1", pattern = "hello", action = RuleAction.Unmention, channel = "c2"))
        open()
        sayShared("c2", "c3")
        assertEquals(listOf("c3-copy"), notified)
    }

    @Test
    fun withBothLoudItNotifiesOnce() {
        open()
        sayShared("c2", "c3")
        assertEquals(listOf("c2-copy"), notified)
    }

    @Test
    fun theLaterCopyIsNotAnotherEntryOrUnreadMention() {
        open()
        alertsOff("c2")
        sayShared("c2", "c3")
        assertEquals(listOf("c2-copy"), mentions)
        assertEquals(mapOf("c2" to 1), chat.unreadMentions.value)
    }

    @Test
    fun aThirdCopyDoesNotNotifyAgain() {
        open()
        alertsOff("c2")
        sayShared("c2", "c3", "c4")
        assertEquals(listOf("c3-copy"), notified)
    }

    @Test
    fun withBothQuietItNeverNotifies() {
        open()
        alertsOff("c2")
        alertsOff("c3")
        sayShared("c2", "c3")
        assertEquals(emptyList<String>(), notified)
        assertEquals(listOf("c2-copy"), mentions)
    }

    @Test
    fun aMentionSeenInTheQuietChannelOnScreenDoesNotNotify() {
        open()
        alertsOff("c1")
        sayShared("c1", "c3")
        assertEquals(emptyList<String>(), notified)
    }

    @Test
    fun aMentionSeenInTheSecondChannelDoesNotNotifyFromAThird() {
        open()
        alertsOff("c2")
        sayShared("c2", "c1", "c3")
        assertEquals(emptyList<String>(), notified)
    }

    @Test
    fun aMissedMentionNotifiesFromTheLoudChannelToo() {
        rules.value = listOf(ChatRule(id = "1", pattern = "hello", action = RuleAction.Silence, channel = "c2"))
        open()
        pass(15_000)
        names.forEach { say(it, "live-$it") }
        reconnect { sayShared("c2", "c3") }
        pass(15_000)
        assertEquals(listOf("c2-copy"), mentions)
        assertEquals(listOf("c3-copy"), notified)
    }
}
