package me.lesh.chatter.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.auth.Account
import me.lesh.chatter.chat.ChatCommand
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.CommandOutcome
import me.lesh.chatter.chat.GivenPenalties
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.ModerationUndo
import me.lesh.chatter.chat.PenaltySource
import me.lesh.chatter.chat.PinnedMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the user card does as a mod, and what it offers to take back. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatModerationTest {
    private class Run(val channel: String, val command: ChatCommand, val account: Account?) {
        val outcome = CompletableDeferred<CommandOutcome>()
    }

    private val mod = Account(login = "mod", userId = "1", token = "token-1", refreshToken = null, expiresAt = 0)
    private val other = Account(login = "other", userId = "2", token = "token-2", refreshToken = null, expiresAt = 0)
    private val runs = mutableListOf<Run>()
    private val offers = mutableListOf<ModerationUndo>()
    private val told = mutableListOf<UiMessage>()
    private val statuses = mutableListOf<String>()
    private val worked = CommandOutcome("", worked = true)
    private val refused = CommandOutcome("", worked = false)
    private val message = ChatItem("m1", "forsen", MessageKind.Chat, timestamp = 0, login = "viewer", displayName = "Viewer")

    private fun TestScope.moderation() = ChatModeration(
        scope = backgroundScope,
        run = { channel, command, account -> Run(channel, command, account).also { runs += it }.outcome },
        setStatus = { channel, login, status, account -> statuses += "$channel $login $status as ${account?.login}" },
        offerUndo = { offers += it },
        tell = { told += it },
    ).apply { account = mod }

    @Test
    fun offersToTakeATimeoutBackOnceTwitchTookIt() = runTest {
        moderation().timeOut(message, seconds = 600, reason = null)
        runCurrent()
        assertEquals(ChatCommand.Timeout("viewer", 600, null), runs.single().command)
        assertEquals(0, offers.size)

        runs.single().outcome.complete(worked)
        runCurrent()
        assertEquals("Viewer", offers.single().name)
        assertEquals(true, offers.single().timeout)
    }

    @Test
    fun offersNothingForARefusedBan() = runTest {
        moderation().ban(message, reason = "spam")
        runCurrent()
        runs.single().outcome.complete(refused)
        runCurrent()
        assertEquals(0, offers.size)
    }

    @Test
    fun takesABanBackAsTheAccountThatGaveIt() = runTest {
        val moderation = moderation()
        moderation.ban(message, reason = null)
        runCurrent()
        moderation.account = other
        runs.single().outcome.complete(worked)
        runCurrent()

        moderation.undo(offers.single())
        runCurrent()
        assertEquals(ChatCommand.Unban("viewer"), runs.last().command)
        assertSame(mod, runs.last().account)

        runs.last().outcome.complete(refused)
        runCurrent()
        assertEquals(listOf(UiMessage(R.string.undo_ban_failed, fill = "Viewer")), told)
    }

    @Test
    fun anOfferIsWithdrawnOnceAnotherModBansAndUndoSaysWhy() = runTest {
        val penalties = GivenPenalties()
        val moderation = moderation()
        moderation.timeOut(message, seconds = 600, reason = null)
        runCurrent()
        val given = penalties.asking("forsen", runs.single().command)
        runs.single().outcome.complete(worked.copy(given = given))
        runCurrent()

        val pill = async { ModerationOffer(offers.single()).whileOffered { awaitCancellation() } }
        runCurrent()
        assertTrue(pill.isActive)
        penalties.reported("forsen", "viewer", seconds = null, PenaltySource.Irc, byUser = true)
        runCurrent()
        assertNull(pill.await())

        moderation.undo(offers.single())
        runCurrent()
        runs.last().outcome.complete(refused)
        runCurrent()
        assertEquals(listOf(UiMessage(R.string.undo_banned_since, fill = "Viewer")), told)
    }

    @Test
    fun anOfferThatStandsGivesTheAnswer() = runTest {
        val offer = ModerationOffer(ModerationUndo("forsen", "viewer", "Viewer", timeout = true, mod))
        assertEquals("tapped", offer.whileOffered { "tapped" })
    }

    @Test
    fun runsTheRestInTheMessagesChannelWithoutAnUndo() = runTest {
        val moderation = moderation()
        moderation.delete(message)
        moderation.pin(message, seconds = 60)
        moderation.unpin(PinnedMessage(message, pinnedBy = "mod", endsAt = null))
        moderation.liftPenalty(message, timeoutOnly = false)
        moderation.liftPenalty(message, timeoutOnly = true)
        moderation.setLowTrust(message, LowTrust.Monitored)
        runs.forEach { it.outcome.complete(worked) }
        runCurrent()

        assertEquals(
            listOf(
                ChatCommand.Delete("m1"),
                ChatCommand.Pin("m1", 60),
                ChatCommand.Unpin("m1"),
                ChatCommand.Unban("viewer"),
                ChatCommand.Unban("viewer", timeoutOnly = true),
            ),
            runs.map { it.command },
        )
        assertEquals(listOf("forsen"), runs.map { it.channel }.distinct())
        assertEquals(listOf(mod), runs.map { it.account }.distinct())
        assertEquals(listOf("forsen viewer Monitored as mod"), statuses)
        assertEquals(0, offers.size)
    }

    @Test
    fun aMessageWithoutAnAuthorBansNobody() = runTest {
        moderation().ban(message.copy(login = null), reason = null)
        runCurrent()
        assertEquals(0, runs.size)
    }
}
