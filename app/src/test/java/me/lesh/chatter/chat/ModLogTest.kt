package me.lesh.chatter.chat

import me.lesh.chatter.eventsub.ModAction
import me.lesh.chatter.eventsub.ModTarget
import me.lesh.chatter.settings.Settings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModLogTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val buffers = MessageBuffers(scope, dispatcher, MutableStateFlow(Settings()))
    private var clock = 1_000_000L
    private val log = ModLog(buffers, { mod, action ->
        when (action) {
            is ModAction.Timeout -> "$mod timed out ${action.target.name} for ${action.seconds}s"
            is ModAction.Ban -> "$mod banned ${action.target.name}"
            ModAction.Clear -> "$mod cleared"
            is ModAction.Unban -> "$mod unbanned ${action.target.name}"
            else -> null
        }
    }, now = { clock })
    private val viewer = ModTarget("viewer", "Viewer")

    private fun lines(body: (shown: () -> List<String>) -> Unit) = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        body {
            advanceUntilIdle()
            buffers.messages("forsen").value.map { it.text }
        }
        watcher.cancel()
    }

    @Test
    fun eventSubNamesTheModOnTheLineIrcWrote() = lines { shown ->
        log.fromIrc("forsen", "viewer", 600, "viewer has been timed out for 600 seconds.")
        // Worked out from when the timeout ends, so a second off; IRC's number wins.
        log.fromEventSub("forsen", "Mod", ModAction.Timeout(viewer, 599, reason = null))
        assertEquals(listOf("Mod timed out Viewer for 600s"), shown())
    }

    @Test
    fun ircIsSkippedWhenEventSubWasFirst() = lines { shown ->
        log.fromEventSub("forsen", "Mod", ModAction.Ban(viewer, reason = null))
        log.fromIrc("forsen", "VIEWER", null, "viewer has been banned.")
        assertEquals(listOf("Mod banned Viewer"), shown())
    }

    @Test
    fun aClearPairsWithTheClearOnly() = lines { shown ->
        log.fromIrc("forsen", null, null, "Chat has been cleared by a moderator.")
        log.fromEventSub("forsen", "Mod", ModAction.Ban(viewer, reason = null))
        log.fromEventSub("forsen", "Mod", ModAction.Clear)
        assertEquals(listOf("Mod cleared", "Mod banned Viewer"), shown())
    }

    @Test
    fun eachLinePairsOnce() = lines { shown ->
        log.fromEventSub("forsen", "Mod", ModAction.Timeout(viewer, 10, reason = null))
        log.fromIrc("forsen", "viewer", 10, "viewer has been timed out for 10 seconds.")
        log.fromIrc("forsen", "viewer", 600, "viewer has been timed out for 600 seconds.")
        log.fromEventSub("forsen", "Other", ModAction.Timeout(viewer, 599, reason = null))
        assertEquals(listOf("Mod timed out Viewer for 10s", "Other timed out Viewer for 600s"), shown())
    }

    @Test
    fun aTimeoutAndABanRightAfterArePairedEachWithItsOwn() = lines { shown ->
        log.fromIrc("forsen", "viewer", 600, "viewer has been timed out for 600 seconds.")
        log.fromIrc("forsen", "viewer", null, "viewer has been banned.")
        log.fromEventSub("forsen", "Mod", ModAction.Timeout(viewer, 599, reason = null))
        log.fromEventSub("forsen", "Mod", ModAction.Ban(viewer, reason = null))
        assertEquals(listOf("Mod timed out Viewer for 600s", "Mod banned Viewer"), shown())
    }

    @Test
    fun twoWaitingTimeoutsPairByLength() = lines { shown ->
        log.fromIrc("forsen", "viewer", 10, "viewer has been timed out for 10 seconds.")
        log.fromIrc("forsen", "viewer", 600, "viewer has been timed out for 600 seconds.")
        log.fromEventSub("forsen", "Mod", ModAction.Timeout(viewer, 9, reason = null))
        log.fromEventSub("forsen", "Other", ModAction.Timeout(viewer, 599, reason = null))
        assertEquals(listOf("Mod timed out Viewer for 10s", "Other timed out Viewer for 600s"), shown())
    }

    @Test
    fun anotherModsTimeoutOfAnotherLengthGetsItsOwnLine() = lines { shown ->
        log.fromIrc("forsen", "viewer", 10, "viewer has been timed out for 10 seconds.")
        log.fromEventSub("forsen", "Other", ModAction.Timeout(viewer, 600, reason = null))
        log.fromIrc("forsen", "viewer", 600, "viewer has been timed out for 600 seconds.")
        assertEquals(listOf("viewer has been timed out for 10 seconds.", "Other timed out Viewer for 600s"), shown())
    }

    @Test
    fun aCommandLearnsWhetherTheChatSaidIt() = lines {
        val asked = clock
        assertFalse(log.saidSince("forsen", "viewer", timeout = true, since = asked))
        clock += 500
        log.fromEventSub("forsen", "Mod", ModAction.Timeout(viewer, 10, reason = null))
        assertTrue(log.saidSince("forsen", "viewer", timeout = true, since = asked))
        assertFalse(log.saidSince("forsen", "viewer", timeout = false, since = asked))
        assertFalse(log.saidSince("forsen", "viewer", timeout = true, since = clock + 1))
    }

    /** Undo on the user card unbans; EventSub's line names the mod, so the command's own is skipped. */
    @Test
    fun aCommandLearnsWhetherTheChatSaidTheBanWasLifted() = lines { shown ->
        val asked = clock
        log.fromIrc("forsen", "viewer", null, "viewer has been banned.")
        log.fromEventSub("forsen", "Mod", ModAction.Ban(viewer, reason = null))
        assertFalse(log.liftedSince("forsen", "viewer", since = asked))
        clock += 500
        log.fromEventSub("forsen", "Mod", ModAction.Unban(viewer))
        assertTrue(log.liftedSince("forsen", "VIEWER", since = asked))
        assertFalse(log.liftedSince("forsen", "viewer", since = clock + 1))
        assertEquals(listOf("Mod banned Viewer", "Mod unbanned Viewer"), shown())
    }

    /** `/warn`: EventSub's line names the mod and the reason, so the command's own is skipped. */
    @Test
    fun aCommandLearnsWhetherTheChatSaidTheWarning() = lines {
        val asked = clock
        assertFalse(log.warnedSince("forsen", "viewer", since = asked))
        clock += 500
        log.fromEventSub("forsen", "Mod", ModAction.Warn(viewer, reason = "no spoilers"))
        assertTrue(log.warnedSince("forsen", "VIEWER", since = asked))
        assertFalse(log.warnedSince("forsen", "viewer", since = clock + 1))
        assertFalse(log.saidSince("forsen", "viewer", timeout = false, since = asked))
        assertFalse(log.liftedSince("forsen", "viewer", since = asked))
    }

    @Test
    fun anEndedTimeoutCountsAsLifted() = lines {
        val asked = clock
        log.fromEventSub("forsen", "Mod", ModAction.Untimeout(viewer))
        assertTrue(log.liftedSince("forsen", "viewer", since = asked))
        assertFalse(log.saidSince("forsen", "viewer", timeout = false, since = asked))
    }

    @Test
    fun withoutEventSubIrcSaysItAlone() = lines { shown ->
        log.fromIrc("forsen", "viewer", null, "viewer has been banned.")
        clock += 60_000
        log.fromIrc("forsen", "viewer", null, "viewer has been banned.")
        assertEquals(listOf("viewer has been banned.", "viewer has been banned."), shown())
    }

    @Test
    fun aRepeatLaterIsANewLine() = lines { shown ->
        log.fromIrc("forsen", "viewer", 60, "first")
        clock += 60_000
        log.fromEventSub("forsen", "Mod", ModAction.Timeout(viewer, 60, reason = null))
        assertEquals(listOf("first", "Mod timed out Viewer for 60s"), shown())
    }

    @Test
    fun whatIrcNeverSaysIsAddedAsItComes() = lines { shown ->
        log.fromEventSub("forsen", "Mod", ModAction.Unban(viewer))
        log.fromEventSub("forsen", "Mod", ModAction.Mode(ModAction.ChatModeKind.Slow, on = true, value = 30))
        assertEquals(listOf("Mod unbanned Viewer"), shown())
    }

    private val deletion = ModAction.Delete(viewer, "m1", "hi")

    private fun message(id: String) =
        ChatItem(id = id, channel = "forsen", kind = MessageKind.Chat, timestamp = clock, login = "viewer", text = "hi $id")

    /** Every row of the chat as its text, whether it is deleted, and by whom. */
    private fun marks(body: (shown: () -> List<Triple<String, Boolean, String?>>) -> Unit) = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        body {
            advanceUntilIdle()
            buffers.messages("forsen").value.map { Triple(it.text, it.deleted, it.deletedBy) }
        }
        watcher.cancel()
    }

    @Test
    fun eventSubNamesTheModOnAMessageIrcStruckThrough() = marks { shown ->
        buffers.add(message("m1"))
        log.deletedFromIrc("forsen", "m1")
        log.fromEventSub("forsen", "Mod", deletion)
        assertEquals(listOf(Triple("hi m1", true, "Mod")), shown())
    }

    @Test
    fun ircChangesNothingWhenEventSubWasFirst() = marks { shown ->
        buffers.add(message("m1"))
        log.fromEventSub("forsen", "Mod", deletion)
        log.deletedFromIrc("forsen", "m1")
        assertEquals(listOf(Triple("hi m1", true, "Mod")), shown())
    }

    @Test
    fun aDeletionBeforeItsMessageArrivedIsNamedWhenIrcCatchesUp() = marks { shown ->
        log.fromEventSub("forsen", "Mod", deletion)
        buffers.add(message("m1"))
        buffers.add(message("m2"))
        log.deletedFromIrc("forsen", "m2")
        log.deletedFromIrc("forsen", "m1")
        assertEquals(listOf(Triple("hi m1", true, "Mod"), Triple("hi m2", true, null)), shown())
    }

    @Test
    fun withoutEventSubIrcStrikesItThroughUnnamed() = marks { shown ->
        buffers.add(message("m1"))
        log.deletedFromIrc("forsen", "m1")
        assertEquals(listOf(Triple("hi m1", true, null)), shown())
    }

    @Test
    fun aLateCatchUpIsNotNamed() = marks { shown ->
        log.fromEventSub("forsen", "Mod", deletion)
        clock += 60_000
        buffers.add(message("m1"))
        log.deletedFromIrc("forsen", "m1")
        assertEquals(listOf(Triple("hi m1", true, null)), shown())
    }
}
