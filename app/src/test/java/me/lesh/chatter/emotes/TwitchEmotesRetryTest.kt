package me.lesh.chatter.emotes

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.BttvChannel
import me.lesh.chatter.net.BttvEmote
import me.lesh.chatter.net.FfzGlobal
import me.lesh.chatter.net.FfzRoom
import me.lesh.chatter.net.HelixEmote
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.net.SevenTvEmoteSet
import me.lesh.chatter.net.SevenTvUser
import me.lesh.chatter.net.ThirdPartyEmoteApi
import me.lesh.chatter.net.TwitchEmoteApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** The account's Twitch emotes in a process that lives on, as Chatter's does for days. */
@OptIn(ExperimentalCoroutinesApi::class)
class TwitchEmotesRetryTest {
    private class Twitch : TwitchEmoteApi {
        var listed = listOf("Kappa")
        var fails: Exception? = null
        var asked = 0
        /** While set, the answer waits for it. */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun userEmotes(userId: String): List<HelixEmote> {
            asked++
            gate?.await()
            fails?.let { throw it }
            return listed.map { HelixEmote(id = "id-$it", name = it, emoteType = "globals", ownerId = "0") } +
                subs.map { (name, channel) -> HelixEmote(id = "id-$name", name = name, emoteType = "subscriptions", ownerId = channel) }
        }

        override suspend fun channelEmotes(channelId: String) = emptyList<HelixEmote>()
        override suspend fun isFollowing(userId: String, channelId: String) = false

        /** Sub emotes and their channel's id. */
        var subs = emptyMap<String, String>()
        var namesFail: Exception? = null
        /** Channels Twitch no longer knows, such as suspended ones. */
        val gone = mutableSetOf<String>()
        val namesAsked = mutableListOf<List<String>>()

        override suspend fun usersById(ids: List<String>): List<HelixUser> {
            namesAsked += ids
            namesFail?.let { throw it }
            return (ids - gone).map { HelixUser(it, "channel$it", "Channel$it") }
        }
    }

    private object NoThirdParty : ThirdPartyEmoteApi {
        override suspend fun bttvGlobal() = emptyList<BttvEmote>()
        override suspend fun bttvChannel(channelId: String) = BttvChannel()
        override suspend fun ffzGlobal() = FfzGlobal()
        override suspend fun ffzChannel(channelId: String) = FfzRoom()
        override suspend fun sevenTvGlobal() = SevenTvEmoteSet("global")
        override suspend fun sevenTvChannel(channelId: String): SevenTvUser? = null
    }

    private val twitch = Twitch()
    private var clock = 1_000_000L
    @get:Rule val folder = TemporaryFolder()
    private val files by lazy { TwitchEmoteFiles(folder.root.resolve("twitch-emotes")) }
    private var emotes = EmoteRepository(twitch, NoThirdParty) { clock }

    private fun startApp() {
        emotes = EmoteRepository(twitch, NoThirdParty, twitchFiles = files) { clock }
    }

    /** What AppContainer does with the emotes when the account is logged in, once per account and process. */
    private suspend fun logIn() {
        emotes.loadGlobal()
        emotes.loadTwitchUserEmotes("1")
    }

    /** What AppContainer does with the emotes each time the app comes back on screen. */
    private suspend fun openAppAgain() {
        emotes.refreshTwitchUserEmotes("1")
        emotes.retryMissing()
    }

    private fun names() = emotes.available(null).map { it.name }

    private fun TestScope.wait(millis: Long) {
        clock += millis
        testScheduler.advanceTimeBy(millis)
    }

    @Test
    fun emotesThatFailedAtLoginComeOnceTwitchAnswers() = runTest {
        twitch.fails = HttpException(503, "Service Unavailable")
        logIn()

        twitch.fails = null
        repeat(3) {
            wait(60 * 60_000L)
            openAppAgain()
        }

        assertEquals(listOf("Kappa"), names())
    }

    @Test
    fun emotesThatFailedWithoutANetworkComeOnceItIsBack() = runTest {
        twitch.fails = IOException("Unable to resolve host \"api.twitch.tv\"")
        logIn()

        twitch.fails = null
        openAppAgain()

        assertEquals(listOf("Kappa"), names())
    }

    @Test
    fun emotesOfANewSubComeOnceTheListIsOld() = runTest {
        logIn()
        twitch.listed = listOf("Kappa", "forsenE")

        repeat(3) {
            wait(24 * 60 * 60_000L)
            openAppAgain()
        }

        assertEquals("asked Twitch ${twitch.asked} time(s) in three days", listOf("Kappa", "forsenE"), names())
    }

    @Test
    fun freshEmotesAreNotAskedForAgain() = runTest {
        logIn()
        repeat(5) {
            wait(60 * 60_000L)
            openAppAgain()
        }
        assertEquals(1, twitch.asked)
    }

    @Test
    fun whileTwitchFailsItIsAskedWithGrowingPauses() = runTest {
        twitch.fails = HttpException(401, """{"message":"Missing scope: user:read:emotes"}""")
        logIn()

        repeat(8 * 60) {
            wait(60_000)
            openAppAgain()
        }

        assertTrue("asked ${twitch.asked} times in eight hours, opened every minute", twitch.asked in 10..25)
    }

    @Test
    fun aPauseFromALostNetworkEndsWithIt() = runTest {
        twitch.fails = IOException("Unable to resolve host \"api.twitch.tv\"")
        logIn()
        repeat(10) { openAppAgain() }
        assertEquals("no pause after the first one only", 2, twitch.asked)

        twitch.fails = null
        emotes.networkIsBack()
        openAppAgain()
        assertEquals(listOf("Kappa"), names())
    }

    @Test
    fun aPauseTwitchCausedStaysWhenTheChatReconnects() = runTest {
        twitch.fails = HttpException(503, "Service Unavailable")
        logIn()
        repeat(10) {
            emotes.networkIsBack()
            openAppAgain()
        }
        assertEquals(2, twitch.asked)
    }

    @Test
    fun openingTheAppDuringALoadStartsNoSecondOne() = runTest {
        logIn()
        wait(7 * 60 * 60_000L)
        twitch.gate = CompletableDeferred()
        repeat(3) { launch { openAppAgain() } }
        runCurrent()
        assertEquals(2, twitch.asked)
        twitch.gate!!.complete(Unit)
    }

    @Test
    fun theFirstLoadIsLeftToTheLogin() = runTest {
        openAppAgain()
        assertEquals(0, twitch.asked)
    }

    @Test
    fun anAnswerForThePreviousAccountIsDropped() = runTest {
        logIn()
        wait(7 * 60 * 60_000L)
        twitch.listed = listOf("PreviousAccountsEmote")
        twitch.gate = CompletableDeferred()
        launch { openAppAgain() }
        runCurrent()

        emotes.clearAccountEmotes()
        twitch.gate!!.complete(Unit)
        runCurrent()
        openAppAgain()

        assertEquals(emptyList<String>(), names())
        assertEquals("nor is it asked for again", 2, twitch.asked)
    }

    // ---- the names of the channels they belong to ----------------------------------------------

    private fun channelNames() = emotes.twitchOwners.values.map { it.name }.toSet()

    @Test
    fun channelNamesThatFailedComeWithoutTheEmotesAgain() = runTest {
        twitch.subs = mapOf("forsenE" to "1", "xqcL" to "2")
        twitch.namesFail = HttpException(503, "Service Unavailable")
        startApp()
        logIn()
        assertEquals(emptySet<String>(), channelNames())

        twitch.namesFail = null
        openAppAgain()
        assertEquals(setOf("Channel1", "Channel2"), channelNames())
        assertEquals("the list itself was fine", 1, twitch.asked)

        startApp()
        logIn()
        assertEquals("kept for the next start", setOf("Channel1", "Channel2"), channelNames())
    }

    @Test
    fun channelNamesMissingFromTheLastStartAreAskedFor() = runTest {
        twitch.subs = mapOf("forsenE" to "1")
        twitch.namesFail = IOException("timeout")
        startApp()
        logIn()

        twitch.namesFail = null
        startApp()
        logIn()
        openAppAgain()
        assertEquals(setOf("Channel1"), channelNames())
        assertEquals(1, twitch.asked)
    }

    @Test
    fun channelNamesAreAskedForWithGrowingPausesToo() = runTest {
        twitch.subs = mapOf("forsenE" to "1")
        twitch.namesFail = HttpException(503, "Service Unavailable")
        startApp()
        logIn()
        repeat(5 * 60) {
            wait(60_000)
            openAppAgain()
        }
        assertTrue("asked ${twitch.namesAsked.size} times in five hours", twitch.namesAsked.size in 5..16)
        assertEquals(1, twitch.asked)
    }

    @Test
    fun aChannelTwitchNoLongerKnowsIsNotAskedForAtEachOpening() = runTest {
        twitch.subs = mapOf("forsenE" to "1", "xqcL" to "2")
        twitch.gone += "2"
        startApp()
        logIn()
        repeat(5) { openAppAgain() }
        assertEquals(1, twitch.namesAsked.size)
        assertEquals(setOf("Channel1"), channelNames())
    }
}
