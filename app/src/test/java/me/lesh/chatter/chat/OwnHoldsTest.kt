package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.eventsub.HoldStatus
import me.lesh.chatter.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OwnHoldsTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val buffers = MessageBuffers(scope, dispatcher, MutableStateFlow(Settings()))
    private val clock = 1_000_000L
    private val holds = OwnHolds(
        buffers,
        object : OwnHoldNotices {
            override fun allowed() = "allowed"
            override fun denied() = "denied"
        },
        now = { clock },
    )

    private fun own(id: String, text: String, deleted: Boolean = true, login: String = "me") = ChatItem(
        id = id,
        channel = "forsen",
        kind = MessageKind.Chat,
        timestamp = clock - 1_000,
        login = login,
        text = text,
        isOwn = true,
        deleted = deleted,
    )

    private fun shown(body: (shown: () -> List<ChatItem>) -> Unit) = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        body {
            advanceUntilIdle()
            buffers.messages("forsen").value
        }
        watcher.cancel()
    }

    @Test
    fun anAllowedMessageLosesItsStrokeAndTakesTwitchsId() = shown { shown ->
        // Struck out by IRC's refusal before EventSub said why.
        buffers.add(own("local-1", "hello there"))
        holds.onHeld("forsen", "twitch-1", "hello there", login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Approved)
        val (message, notice) = shown()
        assertEquals("twitch-1", message.id)
        assertEquals(false, message.deleted)
        assertEquals("allowed", notice.text)
    }

    @Test
    fun aHoldTakesTheRefusedMessageNotANewerOneOfTheSameText() = shown { shown ->
        buffers.add(own("local-1", "gg"))
        buffers.add(own("local-2", "gg", deleted = false))
        holds.onHeld("forsen", "twitch-1", "gg", login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Approved)
        assertEquals(listOf("twitch-1", "local-2"), shown().take(2).map { it.id })
    }

    @Test
    fun twoHoldsOfTheSameTextTakeOneMessageEach() = shown { shown ->
        buffers.add(own("local-1", "gg"))
        buffers.add(own("local-2", "gg"))
        holds.onHeld("forsen", "twitch-1", "gg", login = "me")
        holds.onHeld("forsen", "twitch-2", "gg", login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Approved)
        holds.onResolved("forsen", "twitch-2", HoldStatus.Approved)
        assertEquals(setOf("twitch-1", "twitch-2"), shown().take(2).map { it.id }.toSet())
    }

    @Test
    fun aConfirmedMessageIsNeverTaken() = shown { shown ->
        // Sent from another phone, or confirmed by Twitch: it carries Twitch's id.
        buffers.add(own("twitch-0", "gg", deleted = false))
        holds.onHeld("forsen", "twitch-1", "gg", login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Approved)
        assertEquals("twitch-0", shown().first().id)
    }

    @Test
    fun aRepeatMarkDoesNotKeepTheTextsApart() = shown { shown ->
        buffers.add(own("local-1", "same again"))
        holds.onHeld("forsen", "twitch-1", RepeatedMessages.vary("same again"), login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Approved)
        assertEquals(false, shown().first().deleted)
    }

    @Test
    fun aLineOfTheAccountUsedBeforeIsNotTaken() = shown { shown ->
        buffers.add(own("local-1", "gg", login = "before"))
        holds.onHeld("forsen", "twitch-1", "gg", login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Approved)
        assertEquals(listOf("local-1"), shown().filter { it.kind == MessageKind.Chat }.map { it.id })
        assertEquals(true, shown().first().deleted)
    }

    @Test
    fun aResendAfterADenialIsNotTakenForTheFirstTry() = shown { shown ->
        buffers.add(own("local-1", "rude"))
        holds.onHeld("forsen", "twitch-1", "rude", login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Denied)
        // EventSub's hold of the resend before IRC strikes it out.
        buffers.add(own("local-2", "rude", deleted = false))
        holds.onHeld("forsen", "twitch-2", "rude", login = "me")
        holds.onResolved("forsen", "twitch-2", HoldStatus.Approved)
        assertEquals(listOf("local-1", "twitch-2"), shown().filter { it.kind == MessageKind.Chat }.map { it.id })
    }

    @Test
    fun aDeniedMessageStaysStruckOut() = shown { shown ->
        buffers.add(own("local-1", "rude"))
        holds.onHeld("forsen", "twitch-1", "rude", login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Denied)
        assertEquals(listOf(true, false), shown().map { it.deleted })
        assertEquals("denied", shown().last().text)
    }

    @Test
    fun anExpiredHoldSaysNothing() = shown { shown ->
        buffers.add(own("local-1", "rude"))
        holds.onHeld("forsen", "twitch-1", "rude", login = "me")
        holds.onResolved("forsen", "twitch-1", HoldStatus.Expired)
        assertEquals(listOf("local-1"), shown().map { it.id })
    }
}
