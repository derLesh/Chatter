package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The account `me` writes on another device; c2 is a channel not on screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class WrittenElsewhereTest : JoinGapSetup() {
    private val events = mutableListOf<MentionEvent>()

    @Before
    fun openWithTheSwitchOn() {
        settings.value = Settings(readWhenWritingElsewhere = true)
        scope.launch { chat.mentionEvents.collect { events += it } }
        // The unread counts only go out while a chat is shown.
        scope.launch { chat.messages("c1").collect {} }
        openApp()
        pass(2_000)
    }

    private fun mention(id: String, channel: String = "c2") = say(channel, id, "@me $id")

    private fun writeElsewhere(channel: String = "c2", text: String = "hi", tags: String = "id=mine", login: String = "me") =
        transmit(channel, "@$tags;tmi-sent-ts=${phoneTime()};user-id=9 :$login!$login@$login PRIVMSG #$channel :$text")

    private fun unreadMentions(channel: String = "c2") = chat.unreadMentions.value[channel] ?: 0

    private fun unreadMessages(channel: String = "c2") = chat.unreadMessages.value[channel] ?: 0

    /** The inbox as AppContainer fills it: each mention's id and whether it is read. */
    private fun inbox(): Map<String, Boolean> {
        val inbox = MentionInboxRepository(MemoryStore(), MutableStateFlow("9"), scope)
        scope.launch {
            inboxChanges.forEach {
                when (it) {
                    is MentionEvent -> inbox.add(it.item, read = it.seen, account = it.owner!!)
                    is MentionCopy -> inbox.addCopy(it.item, read = it.seen, account = it.owner!!)
                    is AnsweredElsewhere -> inbox.markChannelRead(it.channel, it.owner)
                }
            }
        }
        scope.runCurrent()
        return inbox.mentions.value.associate { it.id to it.read }
    }

    private fun assertNothingCleared() {
        pass(1_000)
        assertEquals(1, unreadMentions())
        assertTrue(unreadMessages() > 0)
        assertEquals(mapOf("m" to false), inbox())
        assertEquals(emptyList<String>(), answered)
        assertEquals(listOf(false), events.map(chat::isAnsweredElsewhere))
    }

    @Test
    fun aMessageFromAnotherDeviceClearsItsChannelOnly() {
        mention("m")
        mention("other", channel = "c3")
        pass(1_000)
        assertEquals(1, unreadMentions())
        writeElsewhere()
        pass(1_000)

        assertEquals(listOf("c2"), answered)
        assertEquals(0, unreadMentions())
        assertEquals(0, unreadMessages())
        assertEquals(1, unreadMentions("c3"))
        assertEquals(mapOf("m" to true, "other" to false), inbox())
    }

    @Test
    fun aMentionRightAfterItStaysUnread() {
        mention("before")
        writeElsewhere()
        mention("after")
        pass(1_000)

        assertEquals(1, unreadMentions())
        assertEquals(1, unreadMessages())
        assertEquals(mapOf("before" to true, "after" to false), inbox())
        assertEquals(listOf("before" to true, "after" to false), events.map { it.item.id to chat.isAnsweredElsewhere(it) })
    }

    @Test
    fun aMentionTheHistoryBringsAfterItIsRead() {
        mention("known", channel = "c3")
        pass(15_000)
        say("c2", "known-too")
        pass(1_000)
        chat.clearUnread("c2")
        serviceStatus = 500
        reconnect { mention("missed") }
        pass(2_000)
        writeElsewhere()
        mention("after")
        pass(1_000)
        serviceStatus = 200
        pass(130_000)

        assertTrue("missed" in shown("c2"))
        assertEquals(mapOf("known" to false, "missed" to true, "after" to false), inbox())
        assertEquals("no notification", listOf("known", "after"), events.map { it.item.id })
        assertEquals(1, unreadMentions())
        assertEquals(1, unreadMessages())
    }

    @Test
    fun nothingHappensWithTheSwitchOff() {
        settings.value = Settings()
        mention("m")
        writeElsewhere()
        assertNothingCleared()
    }

    @Test
    fun someoneElsesMessageClearsNothing() {
        mention("m")
        writeElsewhere(login = "me2")
        assertNothingCleared()
    }

    @Test
    fun aMessageHiddenByTheMuteListCountsToo() {
        settings.value = settings.value.copy(muteKeywords = listOf("spoiler"))
        mention("m")
        writeElsewhere(text = "spoiler")
        pass(1_000)
        assertEquals(mapOf("m" to true), inbox())
    }

    @Test
    fun aCopyFromASharedChatPartnerClearsNothing() {
        mention("m")
        writeElsewhere(tags = "id=copy;room-id=1;source-room-id=77;source-id=mine")
        assertNothingCleared()
    }

    @Test
    fun theOriginalOfASharedChatMessageCounts() {
        mention("m")
        writeElsewhere(tags = "id=mine;room-id=1;source-room-id=1;source-id=mine")
        pass(1_000)
        assertEquals(listOf("c2"), answered)
    }

    /** c3 shares its chat with the muted c2, whose copy of the mention comes first. */
    @Test
    fun aSharedMentionThatReachesTheChannelAfterwardsStillNotifies() {
        scope.launch { channels.setNotify("c2", false) }
        pass(100)
        val copyOfMention = "source-room-id=1;source-id=original :a!a@a PRIVMSG"
        transmit("c2", "@id=first;tmi-sent-ts=${phoneTime()};user-id=5;room-id=1;$copyOfMention #c2 :hello me")
        writeElsewhere(channel = "c3")
        transmit("c3", "@id=second;tmi-sent-ts=${phoneTime()};user-id=5;room-id=2;$copyOfMention #c3 :hello me")
        pass(1_000)
        assertEquals(listOf("second" to false), events.map { it.item.id to chat.isAnsweredElsewhere(it) })
    }

    /** Chatter sends it through Twitch's API, which brings it back to Chatter's own connection. */
    @Test
    fun anAnnouncementClearsNothing() {
        mention("m")
        transmit("c2", "@id=n;login=me;msg-id=announcement;tmi-sent-ts=${phoneTime()};user-id=9 :tmi.twitch.tv USERNOTICE #c2 :hi")
        assertNothingCleared()
    }

    @Test
    fun aMessageSentFromThisPhoneClearsNothing() {
        mention("m")
        scope.launch { chat.send("c2", "hello", replyTo = null) }
        pass(100)
        transmit("c2", "@id=mine :tmi.twitch.tv USERSTATE #c2")
        assertNothingCleared()
    }

    @Test
    fun aHeldMessageFromThisPhoneThatAModLetsThroughClearsNothing() {
        mention("m")
        scope.launch { chat.send("c2", "hello", replyTo = null) }
        pass(100)
        transmit("c2", "@msg-id=msg_rejected :tmi.twitch.tv NOTICE #c2 :held")
        pass(100)
        writeElsewhere(text = "hello")
        assertNothingCleared()
    }

    @Test
    fun aMessageAModLetsThroughLateClearsNothing() {
        mention("m")
        scope.launch { chat.send("c2", "hello", replyTo = null) }
        pass(100)
        transmit("c2", "@msg-id=msg_rejected :tmi.twitch.tv NOTICE #c2 :held")
        pass(5 * 60_000)
        writeElsewhere(text = "hello")
        assertNothingCleared()
    }

    @Test
    fun aMessageOnItsWayWhileTheConnectionChangedClearsNothing() {
        mention("m")
        scope.launch { chat.send("c2", "hello", replyTo = null) }
        pass(100)
        reconnect()
        pass(1_000)
        writeElsewhere(text = "hello")
        assertNothingCleared()
    }

    @Test
    fun aMessageTwitchRefusedHereAndThenWrittenElsewhereCounts() {
        mention("m")
        scope.launch { chat.send("c2", "hello", replyTo = null) }
        pass(100)
        transmit("c2", "@msg-id=msg_slowmode :tmi.twitch.tv NOTICE #c2 :This room is in slow mode.")
        pass(10_000)
        writeElsewhere(text = "hello")
        pass(1_000)
        assertEquals(mapOf("m" to true), inbox())
    }

    @Test
    fun aMessageTwitchNeverConfirmedAndThenWrittenElsewhereCounts() {
        mention("m")
        scope.launch { chat.send("c2", "hello", replyTo = null) }
        pass(60_000)
        writeElsewhere(text = "hello")
        pass(1_000)
        assertEquals(mapOf("m" to true), inbox())
    }

    @Test
    fun aMessageFromElsewhereInTheHistoryAfterAReconnectClearsNothing() {
        mention("m")
        pass(1_000)
        reconnect { writeElsewhere() }
        pass(5_000)
        var own = emptyList<ChatItem>()
        scope.launch { own = chat.messagesFrom("c2", "me") }
        pass(100)
        assertEquals("the history has it", listOf("mine"), own.map { it.id })
        assertNothingCleared()
    }

    /** It has no notification of its own, but a bubble over it would close with the one it came from. */
    @Test
    fun aChannelOnScreenKeepsItsNotification() {
        writeElsewhere(channel = "c1")
        pass(1_000)
        assertEquals(emptyList<String>(), answered)
        assertEquals(1, inboxChanges.size)
    }
}
