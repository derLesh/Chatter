package me.lesh.chatter.emotes

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.SevenTvPresenceApi
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class SevenTvPresenceTest {
    private val api = FakeApi()
    private var allowed = true
    /** Accounts that have not agreed; the others follow [allowed]. */
    private val refusing = mutableSetOf<String>()
    private var clock = 1_789_992_000_000L

    private fun TestScope.presence() = SevenTvPresence(api, this, allowed = { it !in refusing && allowed }) { clock }

    private class FakeApi : SevenTvPresenceApi {
        /** 7TV ids by Twitch id, of those who wear something. */
        val wearers = mutableMapOf("42" to "SEVENTV42")
        var down = false
        /** Holds 7TV's answers back until completed. */
        var gate: CompletableDeferred<Unit>? = null
        val lookups = mutableListOf<String>()
        val told = mutableListOf<Pair<String, String>>()

        override suspend fun wearerId(twitchUserId: String): String? {
            lookups += twitchUserId
            gate?.await()
            if (down) throw IOException("7TV is down")
            return wearers[twitchUserId]
        }

        override suspend fun tellPresence(sevenTvId: String, channelId: String) {
            told += sevenTvId to channelId
        }
    }

    @Test
    fun aChannelIsToldOnceAMinute() = runTest {
        val presence = presence()
        presence.wrote("42", "a")
        runCurrent()
        clock += 59_000
        presence.wrote("42", "a")
        presence.wrote("42", "b")
        runCurrent()
        assertEquals(listOf("SEVENTV42" to "a", "SEVENTV42" to "b"), api.told)

        clock += 1_000
        presence.wrote("42", "a")
        runCurrent()
        assertEquals(3, api.told.size)
        assertEquals("looked up once for all of them", 1, api.lookups.size)
    }

    @Test
    fun nothingGoesTo7tvWhileItIsSwitchedOff() = runTest {
        val presence = presence()
        allowed = false
        presence.wrote("42", "a")
        runCurrent()
        assertEquals(emptyList<String>(), api.lookups)
        assertEquals(emptyList<Pair<String, String>>(), api.told)

        allowed = true
        presence.wrote("42", "a")
        runCurrent()
        assertEquals("the message right after switching it on counts", 1, api.told.size)
    }

    @Test
    fun switchingItOffCountsWhile7tvIsStillAnswering() = runTest {
        val presence = presence()
        val gate = CompletableDeferred<Unit>().also { api.gate = it }
        api.wearers["7"] = "SEVENTV7"
        presence.wrote("42", "a")
        presence.wrote("7", "a")
        runCurrent()
        allowed = false
        gate.complete(Unit)
        runCurrent()
        assertEquals("the second one was still waiting", listOf("42"), api.lookups)
        assertEquals(emptyList<Pair<String, String>>(), api.told)

        allowed = true
        presence.wrote("42", "a")
        runCurrent()
        assertEquals("nothing was told yet, so nothing has to be waited for", listOf("SEVENTV42" to "a"), api.told)
    }

    @Test
    fun theMinuteStartsWhen7tvIsToldNotWhenItIsAsked() = runTest {
        val presence = presence()
        val gate = CompletableDeferred<Unit>().also { api.gate = it }
        presence.wrote("42", "a")
        runCurrent()
        clock += 20_000
        presence.wrote("42", "a")
        gate.complete(Unit)
        runCurrent()
        assertEquals("both messages together", 1, api.told.size)

        clock += 59_000
        presence.wrote("42", "a")
        runCurrent()
        assertEquals(1, api.told.size)
        clock += 1_000
        presence.wrote("42", "a")
        runCurrent()
        assertEquals(2, api.told.size)
    }

    @Test
    fun whoWearsNothingIsOnlyLookedUpOnceAnHour() = runTest {
        val presence = presence()
        presence.wrote("7", "a")
        runCurrent()
        clock += 30 * 60_000
        presence.wrote("7", "a")
        runCurrent()
        assertEquals(listOf("7"), api.lookups)
        assertEquals(emptyList<Pair<String, String>>(), api.told)

        api.wearers["7"] = "SEVENTV7"
        clock += 30 * 60_000
        presence.wrote("7", "a")
        runCurrent()
        assertEquals(listOf("SEVENTV7" to "a"), api.told)
    }

    @Test
    fun anotherAccountIsLookedUpForItself() = runTest {
        val presence = presence()
        api.wearers["7"] = "SEVENTV7"
        presence.wrote("42", "a")
        presence.wrote("7", "a")
        runCurrent()
        assertEquals(listOf("SEVENTV42" to "a", "SEVENTV7" to "a"), api.told)

        presence.wrote("42", "b")
        runCurrent()
        assertEquals("switching back asks nothing again", listOf("42", "7"), api.lookups)
    }

    @Test
    fun anAccountThatHasNotAgreedIsNotEvenLookedUp() = runTest {
        val presence = presence()
        api.wearers["7"] = "SEVENTV7"
        refusing += "7"
        presence.wrote("7", "a")
        presence.wrote("42", "a")
        runCurrent()
        assertEquals(listOf("42"), api.lookups)
        assertEquals(listOf("SEVENTV42" to "a"), api.told)
    }

    @Test
    fun aFailedLookupIsTriedAgainWithALaterMessage() = runTest {
        val presence = presence()
        api.down = true
        presence.wrote("42", "a")
        presence.wrote("42", "a")
        runCurrent()
        assertEquals("not with every message", 1, api.lookups.size)
        api.down = false
        clock += 60_000
        presence.wrote("42", "a")
        runCurrent()
        assertEquals(listOf("SEVENTV42" to "a"), api.told)
    }
}
