package me.lesh.chatter.chat

import me.lesh.chatter.eventsub.ModAction
import me.lesh.chatter.eventsub.ModTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PenalizedChattersTest {
    private var clock = 1_000_000L
    private val chatters = PenalizedChatters { clock }

    private fun penaltyOf(login: String, channel: String = "forsen") = chatters.penalties.value[channel]?.get(login)

    private val spammer = ModTarget("spammer", "Spammer")

    @Test
    fun aTimeoutEndsSecondsFromNow() {
        chatters.timedOut("forsen", "Spammer", 600)
        assertEquals(Penalty.TimedOut(clock, clock + 600_000), penaltyOf("spammer"))
    }

    @Test
    fun theLatestActionCounts() {
        chatters.timedOut("forsen", "spammer", 600)
        chatters.banned("forsen", "spammer")
        assertEquals(Penalty.Banned, penaltyOf("spammer"))
    }

    @Test
    fun eventSubReportsPenaltiesAndTheirEnd() {
        chatters.onModAction("forsen", ModAction.Timeout(spammer, 60, reason = null), byUser = false)
        assertEquals(Penalty.TimedOut(clock, clock + 60_000), penaltyOf("spammer"))
        chatters.onModAction("forsen", ModAction.Untimeout(spammer), byUser = false)
        assertNull(penaltyOf("spammer"))

        chatters.onModAction("forsen", ModAction.Ban(spammer, reason = null), byUser = false)
        assertEquals(Penalty.Banned, penaltyOf("spammer"))
        chatters.onModAction("forsen", ModAction.Unban(spammer), byUser = false)
        assertTrue(chatters.penalties.value.isEmpty())
    }

    @Test
    fun aTimeoutEventSubReportsLateDoesNotHideTheBanAfterIt() {
        chatters.banned("forsen", "spammer")
        chatters.onModAction("forsen", ModAction.Timeout(spammer, 60, reason = null), byUser = false)
        assertTrue(chatters.isBanned("forsen", "Spammer"))

        chatters.onModAction("forsen", ModAction.Unban(spammer), byUser = false)
        chatters.onModAction("forsen", ModAction.Timeout(spammer, 60, reason = null), byUser = false)
        assertEquals(Penalty.TimedOut(clock, clock + 60_000), penaltyOf("spammer"))
    }

    /** Asked for every message in the chat. */
    @Test
    fun liftingWhereNobodyIsPenalizedChangesNothing() {
        chatters.banned("forsen", "spammer")
        val before = chatters.penalties.value
        chatters.lifted("forsen", "someone")
        chatters.lifted("xqc", "spammer")
        assertSame(before, chatters.penalties.value)
    }

    @Test
    fun timeoutsThatRanOutMakeRoomForTheNextPenalty() {
        chatters.timedOut("forsen", "early", 60)
        chatters.banned("forsen", "spammer")
        clock += 61_000
        chatters.banned("forsen", "another")
        assertEquals(setOf("spammer", "another"), chatters.penalties.value["forsen"]?.keys)
    }

    @Test
    fun aChannelKeepsOnlyTheLatestTwoHundred() {
        repeat(201) { chatters.banned("forsen", "bot$it") }
        val kept = chatters.penalties.value.getValue("forsen")
        assertEquals(200, kept.size)
        assertNull(kept["bot0"])
        assertEquals(Penalty.Banned, kept["bot200"])
    }

    @Test
    fun aChannelNoLongerModeratedIsForgotten() {
        chatters.banned("forsen", "spammer")
        chatters.banned("xqc", "spammer")
        chatters.keepOnly(setOf("xqc"))
        assertEquals(setOf("xqc"), chatters.penalties.value.keys)
    }
}
