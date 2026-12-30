package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * c1 (on screen), c2 and c3 share their chats. Twitch sends each message to every one of them, and the
 * copies come in any order.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedMentionReadTest : JoinGapSetup() {
    private lateinit var inbox: MentionInboxRepository
    private lateinit var missed: MissedMentions
    private val seenArriving = mutableListOf<String>()

    @Before
    fun open() {
        openApp()
        pass(2_000)
        val account = MutableStateFlow<String?>("9")
        inbox = MentionInboxRepository(MemoryStore(), account, scope)
        missed = MissedMentions(account, scope)
        scope.launch { chat.allMentions.collect { if (it.seen) seenArriving += it.item.id } }
        scope.runCurrent()
    }

    /** As Twitch documents `source-id` and `source-room-id`: the original names itself as its source. */
    private fun send(channel: String, writtenIn: String, text: String = "hello @me", original: String = "original") {
        val id = if (channel == writtenIn) original else "$original-in-$channel"
        transmit(
            channel,
            "@id=$id;tmi-sent-ts=${phoneTime()};user-id=5;room-id=${names.indexOf(channel)};" +
                "source-room-id=${names.indexOf(writtenIn)};source-id=$original :a!a@a PRIVMSG #$channel :$text",
        )
        pass(100)
    }

    private fun sendInOrder(vararg channels: String, writtenIn: String) = channels.forEach { send(it, writtenIn) }

    /** As AppContainer does it. */
    private fun fillInbox() {
        val changes = inboxChanges.toList()
        inboxChanges.clear()
        scope.launch {
            changes.forEach {
                when (it) {
                    is MentionEvent -> inbox.add(it.item, read = it.seen, account = it.owner!!)
                    is MentionCopy -> inbox.addCopy(it.item, read = it.seen, account = it.owner!!)
                    is AnsweredElsewhere -> inbox.markChannelRead(it.channel, it.owner)
                }
            }
        }
        scope.runCurrent()
    }

    private fun unread(): Int {
        fillInbox()
        return inbox.unreadCount.value
    }

    /** Opens [channel] and returns what its @ button goes through, as in MainViewModel.readMentionsOf. */
    private fun missedOnOpening(channel: String): List<String> {
        fillInbox()
        scope.launch { missed.add(inbox.markChannelRead(channel).map { it.mentionKey }, "9") }
        scope.runCurrent()
        return items(channel).missedMentions(missed.keys.value).map { it.id }
    }

    @Test
    fun oneIsReadWhereItWasWrittenWhicheverCopyComesFirst() {
        sendInOrder("c3", "c2", writtenIn = "c2")
        assertEquals("two copies, one mention", 1, unread())
        assertEquals(listOf("original"), missedOnOpening("c2"))
        assertEquals(0, unread())
    }

    @Test
    fun oneIsReadInAPartnersChatToo() {
        sendInOrder("c2", "c3", writtenIn = "c2")
        assertEquals(listOf("original-in-c3"), missedOnOpening("c3"))
        assertEquals(0, unread())
    }

    @Test
    fun openingAChatWithoutACopyLeavesItUnread() {
        sendInOrder("c3", "c2", writtenIn = "c2")
        missedOnOpening("c4")
        assertEquals(1, unread())
    }

    /** As with an entry stored before the inbox knew where the copies went. */
    @Test
    fun oneOnScreenIsReadByItsSharedId() {
        send("c3", writtenIn = "c2")
        missedOnOpening("c2")
        assertEquals("c2 has no copy yet", 1, unread())
        scope.launch { inbox.markRead(setOf("original")) }
        scope.runCurrent()
        assertEquals(0, unread())
    }

    @Test
    fun aCombinedChatGoesThroughItOnce() {
        sendInOrder("c3", "c2", writtenIn = "c2")
        missedOnOpening("c2")
        missedOnOpening("c3")
        val combined = newestMerged(listOf(items("c2"), items("c3")), showingDeleted = emptyList(), limit = 50)
        assertEquals(listOf("original"), combined.missedMentions(missed.keys.value).map { it.id })
        assertEquals(0, unread())
    }

    @Test
    fun oneSeenArrivingIsReadAndAlertsNobodyWhicheverCopyComesFirst() {
        listOf(listOf("c1", "c2", "c3"), listOf("c2", "c1", "c3"), listOf("c2", "c3", "c1")).forEachIndexed { i, order ->
            order.forEach { send(it, writtenIn = "c1", original = "m$i") }
            pass(2_000)
            assertEquals("$order", 0, unread())
            assertEquals("$order", emptyList<String>(), notified)
            assertEquals("$order", emptyMap<String, Int>(), chat.unreadMentions.value)
            assertEquals("the phone reacts once to $order", i + 1, seenArriving.size)
        }
    }

    @Test
    fun oneSeenInAPartnersChatAlertsNobodyWhenTheOriginalComesFirst() {
        sendInOrder("c1", "c2", writtenIn = "c1")
        pass(2_000)
        val before = seenArriving.size
        send("c2", writtenIn = "c2", original = "second")
        send("c1", writtenIn = "c2", original = "second")
        pass(2_000)
        assertEquals(emptyList<String>(), notified)
        assertEquals(0, unread())
        assertEquals(before + 1, seenArriving.size)
    }

    @Test
    fun oneSeenTakesOnlyItselfFromTheCountOfTheOtherChannel() {
        say("c2", "own", "hello @me")
        send("c2", writtenIn = "c1")
        assertEquals(mapOf("c2" to 2), chat.unreadMentions.value)
        send("c1", writtenIn = "c1")
        assertEquals(mapOf("c2" to 1), chat.unreadMentions.value)
        assertEquals(1, unread())
    }

    @Test
    fun oneThatARuleHidesInTheChatOnScreenStillAlertsAndStaysUnread() {
        rules.value = listOf(ChatRule(id = "1", pattern = "hello", action = RuleAction.Hide, channel = "c1"))
        pass(100)
        sendInOrder("c2", "c1", writtenIn = "c1")
        pass(2_000)
        assertEquals(listOf("original-in-c2"), notified)
        assertEquals(1, unread())
        assertEquals(mapOf("c2" to 1), chat.unreadMentions.value)
    }

    @Test
    fun oneArrivingBehindAnotherPageAlertsAndStaysUnread() {
        chat.windows.setCovered(this, true)
        sendInOrder("c2", "c1", writtenIn = "c1")
        assertEquals(listOf("original-in-c2"), notified)
        assertEquals(1, unread())
    }

    @Test
    fun oneMissedOfflineStaysUnreadInTheOpenChat() {
        pass(15_000)
        names.forEach { say(it, "live-$it", "hello") }
        reconnect { sendInOrder("c2", "c1", writtenIn = "c1") }
        pass(15_000)
        assertEquals(1, unread())
    }

    @Test
    fun anAnswerOnAnotherDeviceReadsOneThatCameToItsChannelLater() {
        settings.value = settings.value.copy(readWhenWritingElsewhere = true)
        pass(100)
        sendInOrder("c3", "c2", writtenIn = "c2")
        assertEquals(1, unread())
        transmit("c2", "@id=mine;tmi-sent-ts=${phoneTime()};user-id=9 :me!me@me PRIVMSG #c2 :hi")
        pass(100)
        assertEquals(0, unread())
    }
}
