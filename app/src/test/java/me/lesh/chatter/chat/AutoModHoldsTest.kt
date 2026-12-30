package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.eventsub.HoldStatus
import me.lesh.chatter.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoModHoldsTest {
    private val emotes = object : EmoteSource {
        override fun lookup(channelId: String?, word: String) = null
        override fun lookupOwnTwitch(channelId: String?, word: String) = null
    }
    private val rooms = Rooms().apply {
        setId("forsen", "1")
        onUserState("forsen", mapOf("badges" to "moderator/1"))
        setId("xqc", "2")
    }
    private val dispatcher = StandardTestDispatcher()
    private val buffers = MessageBuffers(TestScope(dispatcher), dispatcher, MutableStateFlow(Settings()))
    private var clock = 1_000_000L
    private val holds = AutoModHolds(buffers, MessageBuilder(emotes, { _, _, _ -> emptyList() }), rooms, now = { clock })

    private fun held(id: String, channelId: String = "1", at: Long = clock) = EventSubEvent.AutoModHeld(
        channelId = channelId, messageId = id, userId = "9", login = "viewer", displayName = "Viewer",
        text = "some text", fragments = emptyList(), reason = HoldReason.BlockedTerm, heldAt = at,
    )

    private fun resolved(id: String, status: HoldStatus, by: String? = "OtherMod") =
        EventSubEvent.AutoModResolved("1", id, status, moderator = by)

    private fun chat(body: (shown: (String) -> List<ChatItem>) -> Unit) = runTest(dispatcher) {
        buffers.open("forsen")
        buffers.open("xqc")
        val watchers = listOf("forsen", "xqc").map { ch -> launch { buffers.messages(ch).collect {} } }
        body { channel ->
            advanceUntilIdle()
            buffers.messages(channel).value
        }
        watchers.forEach { it.cancel() }
    }

    private fun List<ChatItem>.states() = mapNotNull { it.autoMod?.state }

    @Test
    fun aHeldMessageIsALineInTheChatsTheUserModerates() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        holds.onHeld(held("b", channelId = "2"), owner = "me")
        val line = shown("forsen").single()
        assertEquals("some text", line.text)
        assertEquals("a", line.autoMod?.messageId)
        assertEquals(AutoModHold.State.Pending, line.autoMod?.state)
        assertEquals(emptyList<ChatItem>(), shown("xqc"))
    }

    @Test
    fun theLineSaysWhichModDecided() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        holds.onResolved(resolved("a", HoldStatus.Denied))
        val hold = shown("forsen").single().autoMod
        assertEquals(AutoModHold.State.Denied, hold?.state)
        assertEquals("OtherMod", hold?.decidedBy)
    }

    @Test
    fun aSecondTapDecidesNothing() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        val line = shown("forsen").single()
        assertNotNull(holds.decide(line))
        assertNull(holds.decide(shown("forsen").single()))
        assertEquals(listOf(AutoModHold.State.Deciding), shown("forsen").states())
    }

    @Test
    fun aDecisionTwitchDidNotTakeOpensTheButtonsAgain() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        val hold = holds.decide(shown("forsen").single())!!
        holds.reopen(hold, "forsen")
        assertEquals(listOf(AutoModHold.State.Pending), shown("forsen").states())
    }

    @Test
    fun oneAnotherModDecidedMeanwhileStaysDecided() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        val hold = holds.decide(shown("forsen").single())!!
        holds.onResolved(resolved("a", HoldStatus.Approved))
        holds.reopen(hold, "forsen")
        assertEquals(listOf(AutoModHold.State.Allowed), shown("forsen").states())
    }

    @Test
    fun theUsersOwnDecisionShowsBeforeTwitchSaysSo() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        val hold = holds.decide(shown("forsen").single())!!
        holds.decided(hold, "forsen", allowed = true, by = "Me")
        val decided = shown("forsen").single().autoMod
        assertEquals(AutoModHold.State.Allowed, decided?.state)
        assertEquals("Me", decided?.decidedBy)
    }

    @Test
    fun aDecidedHoldDeliveredAgainIsNotOpenedAgain() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        holds.onResolved(resolved("a", HoldStatus.Approved))
        holds.onHeld(held("a"), owner = "me")
        assertEquals(listOf(AutoModHold.State.Allowed), shown("forsen").states())
    }

    @Test
    fun holdsWhoseEndWasLostExpire() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        clock += AutoModHolds.LIFETIME_MS - 1
        holds.onHeld(held("b"), owner = "me")
        holds.expireLost()
        assertEquals(listOf(AutoModHold.State.Pending, AutoModHold.State.Pending), shown("forsen").states())
        clock += 1
        holds.expireLost()
        assertEquals(listOf(AutoModHold.State.Expired, AutoModHold.State.Pending), shown("forsen").states())
    }

    @Test
    fun aModNoMoreLosesTheLinesDecidedOrNot() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        holds.onHeld(held("b"), owner = "me")
        holds.onResolved(resolved("b", HoldStatus.Denied))
        holds.keepOnly(emptySet())
        assertEquals(emptyList<ChatItem>(), shown("forsen"))
    }

    @Test
    fun theAllowedMessageUnderTheHeldIdDoesNotReplaceTheLine() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        buffers.add(ChatItem(id = "a", channel = "forsen", kind = MessageKind.Chat, timestamp = clock, login = "viewer", text = "some text"))
        assertEquals(2, shown("forsen").size)
    }

    @Test
    fun aPhoneWithASlowClockKeepsAHoldAsLongAsTheOthers() = chat { shown ->
        holds.onHeld(held("a", at = clock + 60_000), owner = "me")
        clock += AutoModHolds.LIFETIME_MS
        holds.expireLost()
        assertEquals(listOf(AutoModHold.State.Expired), shown("forsen").states())
    }

    private fun others(count: Int) = repeat(count) {
        clock++
        buffers.add(ChatItem(id = "$clock", channel = "forsen", kind = MessageKind.Chat, timestamp = clock, login = "x", text = "hi"))
    }

    @Test
    fun aHeldMessageStaysOnTopOfABusyChatUntilItIsDecided() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        others(1_200)
        val list = shown("forsen")
        assertEquals("a", list.first().autoMod?.messageId)
        assertEquals("the chat is as long as ever", Settings().messageLimit, list.size)
        assertEquals("no gap below it", List(499) { "${clock - 498 + it}" }, list.drop(1).map { it.id })

        val hold = holds.decide(list.first())!!
        others(600)
        assertEquals("the decision is on its way", listOf(AutoModHold.State.Deciding), shown("forsen").states())
        holds.decided(hold, "forsen", allowed = false, by = "Me")
        assertEquals("whoever looks at it sees it decided", listOf(AutoModHold.State.Denied), shown("forsen").states())
        others(1)
        assertEquals("then it goes like any other", emptyList<AutoModHold.State>(), shown("forsen").states())
        assertEquals(500, shown("forsen").size)
    }

    @Test
    fun aHeldMessageOfABusyChatGoesOnceItExpired() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        others(600)
        assertEquals(listOf(AutoModHold.State.Pending), shown("forsen").states())
        clock += AutoModHolds.LIFETIME_MS
        holds.expireLost()
        others(1)
        assertEquals(emptyList<AutoModHold.State>(), shown("forsen").states())
    }

    @Test
    fun ofVeryManyHeldMessagesTheNewestStay() = chat { shown ->
        repeat(MAX_HOLDS_KEPT + 10) { holds.onHeld(held("h$it"), owner = "me") }
        others(1_000)
        val kept = shown("forsen").mapNotNull { it.autoMod?.messageId }
        assertEquals(List(MAX_HOLDS_KEPT) { "h${it + 10}" }, kept)
        assertEquals(500, shown("forsen").size)
    }

    @Test
    fun historyAfterAReconnectGoesBetweenAHeldMessageAndTheNewestOnes() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        others(600)
        val missed = List(300) {
            ChatItem(id = "missed$it", channel = "forsen", kind = MessageKind.Chat, timestamp = clock + it, login = "x", text = "hi")
        }
        clock += 1_000
        others(10)
        buffers.merge("forsen", missed)
        val list = shown("forsen")
        assertEquals("a", list.first().autoMod?.messageId)
        assertEquals(500, list.size)
        assertEquals(missed.map { it.id }, list.drop(1 + 189).take(300).map { it.id })
        assertEquals(list.map { it.id }.toSet().size, list.size)
    }

    @Test
    fun aSmallerChatKeepsItsHeldMessages() = chat { shown ->
        holds.onHeld(held("a"), owner = "me")
        others(300)
        buffers.trimAll(100)
        assertEquals(listOf(AutoModHold.State.Pending), shown("forsen").states())
        assertEquals(100, shown("forsen").size)
    }
}
