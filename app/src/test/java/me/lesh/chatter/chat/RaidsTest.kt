package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.ModAction
import me.lesh.chatter.eventsub.ModTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RaidsTest {
    private var now = 1_000L
    private val raids = Raids { now }

    private fun raidTo(target: String) = EventSubEvent.Raided("1", "Forsen", targetLogin = target, targetName = target.uppercase())
    private fun started(target: String) = ModAction.Raid(ModTarget(target, target.uppercase()))

    /** What a chat opened now is offered over time, the newest last. */
    private fun TestScope.open(channel: String): List<String?> {
        val offers = mutableListOf<String?>()
        backgroundScope.launch { raids.offeredIn(channel).collect { offers += it?.target } }
        runCurrent()
        return offers
    }

    private fun TestScope.pass(millis: Long) {
        now += millis
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun aRaidIsOfferedInItsOwnChatForAWhile() = runTest {
        val forsen = open("forsen")
        val xqc = open("xqc")
        raids.onRaid("forsen", raidTo("lirik"))
        runCurrent()
        pass(Raids.OFFERED_MS - 1)
        assertEquals(listOf(null, "lirik"), forsen)
        pass(1)
        assertEquals(listOf(null, "lirik", null), forsen)
        assertEquals(listOf(null), xqc)
    }

    @Test
    fun whoOpensTheChatAMinuteLaterIsOfferedTheRest() = runTest {
        raids.onRaid("forsen", raidTo("lirik"))
        pass(60_000)
        val offers = open("forsen")
        assertEquals(listOf("lirik"), offers)
        pass(Raids.OFFERED_MS - 60_000)
        assertEquals(listOf("lirik", null), offers)
    }

    @Test
    fun aRaidLongOverIsNotOfferedAndOneAboutToBeStaysTappable() = runTest {
        raids.onRaid("forsen", raidTo("lirik"))
        pass(Raids.OFFERED_MS - 100)
        val atTheEnd = open("forsen")
        pass(Raids.SHORTEST_OFFER_MS - 1)
        assertEquals(listOf("lirik"), atTheEnd)
        pass(1)
        assertEquals(listOf("lirik", null), atTheEnd)
        assertEquals(listOf(null), open("forsen"))
    }

    @Test
    fun goingAlongOrClosingEndsTheOffer() = runTest {
        raids.onRaid("forsen", raidTo("lirik"))
        val offers = open("forsen")
        raids.settle(Raid("forsen", "lirik", "LIRIK", at = now))
        runCurrent()
        assertEquals(listOf("lirik", null), offers)
        assertEquals(listOf(null), open("forsen"))
    }

    /** The mod log told the chat when the raid was started. */
    @Test
    fun aModsChatGetsNoSecondLine() {
        raids.onModAction("forsen", started("lirik"))
        assertFalse(raids.onRaid("forsen", raidTo("lirik")))
        assertTrue("the next raid is told again", raids.onRaid("forsen", raidTo("lirik")))
    }

    @Test
    fun aLineIsMissingWhereTheModLogToldOfNoneOrAnother() {
        assertTrue(raids.onRaid("forsen", raidTo("lirik")))
        raids.onModAction("forsen", started("xqc"))
        assertTrue(raids.onRaid("forsen", raidTo("lirik")))
        raids.onModAction("forsen", started("lirik"))
        raids.onModAction("forsen", ModAction.Unraid(ModTarget("lirik", "LIRIK")))
        assertTrue(raids.onRaid("forsen", raidTo("lirik")))
    }
}
