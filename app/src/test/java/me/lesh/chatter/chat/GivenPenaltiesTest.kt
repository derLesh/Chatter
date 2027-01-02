package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GivenPenaltiesTest {
    private var clock = 1_000_000L
    private val penalties = GivenPenalties { clock }

    private fun timeOut(seconds: Int = 600) = penalties.asking("forsen", ChatCommand.Timeout("Viewer", seconds, null))!!.also(penalties::worked)

    private fun irc(seconds: Long?, login: String = "viewer") =
        penalties.reported("forsen", login, seconds, PenaltySource.Irc, byUser = true)

    private fun eventSub(seconds: Long?, byUser: Boolean) =
        penalties.reported("forsen", "viewer", seconds, PenaltySource.EventSub, byUser)

    @Test
    fun theUsersOwnReportsReplaceNothing() {
        val given = timeOut()
        irc(600)
        eventSub(599, byUser = true)
        irc(null, login = "someoneelse")
        assertNull(given.replacedBy.value)
    }

    @Test
    fun anotherModsBanReplacesIt() {
        val given = timeOut()
        irc(null)
        assertEquals(Penalty.Banned, given.replacedBy.value)
    }

    @Test
    fun aSecondTimeoutOfTheSameLengthIsSomeoneElses() {
        val given = timeOut()
        irc(600)
        irc(600)
        assertEquals(Penalty.TimedOut.startingAt(clock, 600), given.replacedBy.value)
    }

    @Test
    fun eventSubTellsAnotherModsTimeoutOfTheSameLengthAtOnce() {
        val given = timeOut()
        eventSub(600, byUser = false)
        assertEquals(Penalty.TimedOut.startingAt(clock, 600), given.replacedBy.value)
    }

    /** As from the same account in a browser. */
    @Test
    fun aBanTheUserGaveElsewhereReplacesItToo() {
        val given = timeOut()
        eventSub(null, byUser = true)
        assertEquals(Penalty.Banned, given.replacedBy.value)
    }

    @Test
    fun aReportLongAfterwardsIsNoLongerTheUsers() {
        val given = timeOut()
        clock += 31_000
        irc(600)
        assertEquals(Penalty.TimedOut.startingAt(clock, 600), given.replacedBy.value)
    }

    @Test
    fun theUsersNextOneReplacesTheLastAndKeepsItsOwnReports() {
        val first = timeOut()
        irc(600)
        val second = penalties.asking("forsen", ChatCommand.Ban("viewer", null))!!
        irc(null)
        penalties.worked(second)
        eventSub(600, byUser = true)
        eventSub(null, byUser = true)
        assertEquals(Penalty.Banned, first.replacedBy.value)
        assertNull(second.replacedBy.value)
    }

    @Test
    fun oneTwitchRefusedExpectsNoReport() {
        val given = timeOut()
        irc(600)
        penalties.refused(penalties.asking("forsen", ChatCommand.Ban("viewer", null))!!)
        irc(null)
        assertEquals(Penalty.Banned, given.replacedBy.value)
    }
}
