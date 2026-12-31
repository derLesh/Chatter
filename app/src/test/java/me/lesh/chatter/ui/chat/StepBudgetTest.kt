package me.lesh.chatter.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How many moving emotes the main thread steps before they are left to the RenderThread. */
class StepBudgetTest {
    private val budget = StepBudget()
    private var now = 10_000L

    /** One second of steps: [emotes] emotes that take [msEach] of it each. True if that was too much. */
    private fun second(emotes: Int, msEach: Float): Boolean {
        var over = false
        repeat(25) {
            now += 40
            over = budget.isOverAfter(((emotes + 1) * msEach * 1_000_000 / 25).toLong(), now) { emotes } || over
        }
        return over
    }

    private fun mostAllowed() = generateSequence(1) { it + 1 }.first { !budget.fits(it, stepping = false) } - 1

    @Test
    fun aDozenEmotesAreSteppedBeforeAnythingIsMeasured() {
        assertTrue(budget.fits(12, stepping = false))
        assertFalse(budget.fits(40, stepping = false))
    }

    @Test
    fun aSlowPhoneIsNoticedWithinASecondAndNotTriedAgain() {
        budget.startMeasuring(now)
        assertTrue(second(emotes = 12, msEach = 25f))
        assertFalse(budget.fits(12, stepping = false))
        assertEquals(6, mostAllowed())
    }

    @Test
    fun aFastPhoneIsAllowedMoreAsItGoes() {
        val before = mostAllowed()
        budget.startMeasuring(now)
        repeat(5) { assertFalse(second(emotes = 10, msEach = 2f)) }
        assertTrue(mostAllowed() > 2 * before)
    }

    @Test
    fun aTouchAfterIdleKeepsADozenSteppedButNotAChatFullOfThem() {
        budget.startMeasuring(now)
        second(emotes = 54, msEach = 11f)
        assertTrue(budget.fits(12, stepping = true))
        assertFalse(budget.fits(54, stepping = true))
    }

    @Test
    fun oneEmoteThatCostsMoreAloneDoesNotRuleOutADozen() {
        budget.startMeasuring(now)
        repeat(20) { assertFalse(second(emotes = 1, msEach = 11f)) }
        assertTrue(budget.fits(12, stepping = false))
    }

    @Test
    fun aChatNearTheLimitDoesNotSwitchBackAndForth() {
        val limit = generateSequence(1) { it + 1 }.first { !budget.fits(it, stepping = true) } - 1
        assertTrue(budget.fits(limit, stepping = true))
        assertFalse(budget.fits(limit, stepping = false))
    }

    @Test
    fun timeWithNothingToStepSaysNothingAboutTheCost() {
        val before = mostAllowed()
        budget.startMeasuring(now)
        now += 60_000
        assertFalse(budget.isOverAfter(1_000, now) { 1 })
        assertEquals(before, mostAllowed())
    }
}
