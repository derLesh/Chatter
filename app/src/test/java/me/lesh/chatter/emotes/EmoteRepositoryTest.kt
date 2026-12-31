package me.lesh.chatter.emotes

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.BttvChannel
import me.lesh.chatter.net.BttvEmote
import me.lesh.chatter.net.FfzEmote
import me.lesh.chatter.net.FfzGlobal
import me.lesh.chatter.net.FfzRoom
import me.lesh.chatter.net.FfzSet
import me.lesh.chatter.net.HelixEmote
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.net.ServiceTrouble
import me.lesh.chatter.net.SevenTvActiveEmote
import me.lesh.chatter.net.SevenTvEmoteData
import me.lesh.chatter.net.SevenTvEmoteSet
import me.lesh.chatter.net.SevenTvHost
import me.lesh.chatter.net.SevenTvSetApi
import me.lesh.chatter.net.SevenTvSetState
import me.lesh.chatter.net.SevenTvUser
import me.lesh.chatter.net.SevenTvUserRef
import me.lesh.chatter.net.ThirdPartyEmoteApi
import me.lesh.chatter.net.TwitchEmoteApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** The emote repository against fake providers, including ones that do not answer. */
class EmoteRepositoryTest {
    private val providers = FakeProviders()
    private val twitch = FakeTwitch()
    private val trouble = ServiceTrouble()
    private var clock = 0L
    private var switchedOn = EmoteProvider.entries.toSet()
    private val emotes = EmoteRepository(twitch, providers, trouble, providersOn = { switchedOn }) { clock }

    private val channel = "22484632"

    // ---- the fakes --------------------------------------------------------------------------

    private class FakeProviders : ThirdPartyEmoteApi {
        /** Emote names per provider; null makes that provider unreachable. */
        var ffz: List<String>? = emptyList()
        var bttv: List<String>? = emptyList()
        var sevenTv: List<String>? = emptyList()
        var calls = 0
        var sharedSevenTvSet = false
        var noSevenTvAccount = false

        /** While set, BTTV's channel answer waits for it. */
        var bttvGate: CompletableDeferred<Unit>? = null

        /** While set, FFZ's channel answer waits for it. */
        var ffzGate: CompletableDeferred<Unit>? = null

        /** While set, BTTV's global answer waits for it. */
        var bttvGlobalGate: CompletableDeferred<Unit>? = null

        /** While set, 7TV's channel answer waits for it, with the emotes it had when asked. */
        var sevenTvGate: CompletableDeferred<Unit>? = null

        private fun <T> answer(names: List<String>?, build: (List<String>) -> T): T {
            calls++
            return build(names ?: throw IOException("provider is down"))
        }

        override suspend fun bttvGlobal(): List<BttvEmote> {
            bttvGlobalGate?.await()
            return answer(bttv) { it.toBttv() }
        }

        override suspend fun bttvChannel(channelId: String): BttvChannel {
            bttvGate?.await()
            return answer(bttv) { BttvChannel(channelEmotes = it.toBttv()) }
        }

        override suspend fun ffzGlobal() =
            answer(ffz) { FfzGlobal(defaultSets = listOf(1), sets = mapOf("1" to FfzSet(it.toFfz()))) }

        override suspend fun ffzChannel(channelId: String): FfzRoom {
            ffzGate?.await()
            return answer(ffz) { FfzRoom(mapOf("1" to FfzSet(it.toFfz()))) }
        }

        override suspend fun sevenTvGlobal() = answer(sevenTv) { SevenTvEmoteSet("global", it.toSevenTv()) }

        var sevenTvChannelCalls = 0

        override suspend fun sevenTvChannel(channelId: String): SevenTvUser? {
            sevenTvChannelCalls++
            if (noSevenTvAccount) return null
            val names = sevenTv
            sevenTvGate?.await()
            return sevenTvUser(channelId, names)
        }

        private fun sevenTvUser(channelId: String, names: List<String>?) = answer(names) {
            SevenTvUser(SevenTvEmoteSet(if (sharedSevenTvSet) "shared-set" else "set-$channelId", it.toSevenTv()), SevenTvUserRef("user-$channelId"))
        }

        private fun List<String>.toBttv() = map { BttvEmote(id = "bttv-$it", code = it) }
        private fun List<String>.toFfz() = mapIndexed { i, name ->
            FfzEmote(id = i.toLong(), name = name, urls = mapOf("2" to "https://cdn.frankerfacez.com/emote/$i/2"))
        }

        /** Names listed as 7TV lists a deleted emote, without a picture. */
        var deleted = emptySet<String>()

        /** Names listed without anything about the emote. */
        var unknown = emptySet<String>()

        /** "name" or "name@id", for an emote renamed away from its first name; a trailing "~" makes it zero-width. */
        private fun List<String>.toSevenTv() = map {
            val entry = it.removeSuffix("~")
            val name = entry.substringBefore('@')
            val id = "stv-${entry.substringAfter('@', name)}"
            SevenTvActiveEmote(
                id = id,
                name = name,
                flags = if (it.endsWith("~")) 1 else 0,
                data = if (name in unknown) null else SevenTvEmoteData(host = SevenTvHost(if (name in deleted) "" else "//cdn.7tv.app/emote/$id")),
            )
        }
    }

    private class FakeTwitch : TwitchEmoteApi {
        var own: List<String> = emptyList()
        /** Sub emotes the user has, per channel id. */
        var subs: Map<String, List<String>> = emptyMap()
        /** Follower emotes the user has, per channel id. */
        var followed: Map<String, List<String>> = emptyMap()
        /** Bits emotes the user unlocked, per channel id. */
        var bits: Map<String, List<String>> = emptyMap()
        var follower: List<String> = emptyList()
        var follows = true

        /** Display names by channel id; ids not in here are not found. */
        var users: Map<String, String> = emptyMap()
        val usersAsked = mutableListOf<List<String>>()

        var userEmoteCalls = 0

        /** While set, the account's emotes wait for it. */
        var userEmotesGate: CompletableDeferred<Unit>? = null

        var userEmotesFail = false

        override suspend fun userEmotes(userId: String): List<HelixEmote> {
            userEmoteCalls++
            if (userEmotesFail) throw IOException("Twitch is down")
            userEmotesGate?.await()
            return ownEmotes()
        }

        private fun ownEmotes() =
            own.map { HelixEmote(id = "twitch-$it", name = it, emoteType = "globals", ownerId = "0") } +
                subs.flatMap { (owner, names) ->
                    names.map { HelixEmote(id = "twitch-$it", name = it, emoteType = "subscriptions", ownerId = owner) }
                } +
                followed.flatMap { (owner, names) ->
                    names.map { HelixEmote(id = "twitch-$it", name = it, emoteType = "follower", ownerId = owner) }
                } +
                bits.flatMap { (owner, names) ->
                    names.map { HelixEmote(id = "twitch-$it", name = it, emoteType = "bitstier", ownerId = owner) }
                }

        override suspend fun usersById(ids: List<String>): List<HelixUser> {
            usersAsked += ids
            return ids.mapNotNull { id -> users[id]?.let { HelixUser(id, it.lowercase(), it, "https://example.com/$id.png") } }
        }

        var followerAsked = 0
        var followerFails: IOException? = null

        /** While set, a channel's emotes wait for it. */
        var channelEmotesGate: CompletableDeferred<Unit>? = null

        override suspend fun channelEmotes(channelId: String): List<HelixEmote> {
            followerAsked++
            followerFails?.let { throw it }
            channelEmotesGate?.await()
            return follower.map { HelixEmote(id = "follower-$it", name = it, emoteType = "follower") }
        }

        var followsFails: IOException? = null

        override suspend fun isFollowing(userId: String, channelId: String): Boolean {
            followsFails?.let { throw it }
            return follows
        }
    }

    // ---- what a name means ------------------------------------------------------------------

    @Test
    fun ffzBeatsBttvBeatsSevenTv() = runTest {
        providers.ffz = listOf("susge")
        providers.bttv = listOf("susge", "catJAM")
        providers.sevenTv = listOf("susge", "catJAM", "peepoHappy")
        emotes.loadChannel(channel, userId = null)

        assertEquals(EmoteProvider.Ffz, emotes.lookup(channel, "susge")?.provider)
        assertEquals(EmoteProvider.Bttv, emotes.lookup(channel, "catJAM")?.provider)
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "peepoHappy")?.provider)
    }

    @Test
    fun aSevenTvRefreshAsksOnlySevenTvHoweverRecentTheLoad() = runTest {
        providers.bttv = listOf("susge")
        emotes.loadChannel(channel, userId = null)
        emotes.refreshChannel(channel)
        val calls = providers.calls

        providers.sevenTv = listOf("peepoHappy")
        emotes.refreshSevenTv(channel)

        assertEquals(calls + 1, providers.calls)
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "peepoHappy")?.provider)
        assertEquals(EmoteProvider.Bttv, emotes.lookup(channel, "susge")?.provider)
    }

    @Test
    fun aSevenTvRefreshDoesNotMakeTheOtherProvidersCurrent() = runTest {
        emotes.loadChannel(channel, userId = null)
        clock = 14 * 60_000L
        emotes.refreshSevenTv(channel)
        clock = 16 * 60_000L
        val calls = providers.calls

        providers.bttv = listOf("susge")
        emotes.refreshChannel(channel)

        assertEquals("FFZ and BTTV asked again", calls + 2, providers.calls)
        assertEquals(EmoteProvider.Bttv, emotes.lookup(channel, "susge")?.provider)
    }

    @Test
    fun sevenTvComingBackDoesNotMakeTheOtherProvidersCurrent() = runTest {
        emotes.loadChannel(channel, userId = null)
        clock = 14 * 60_000L
        providers.sevenTv = null
        emotes.refreshSevenTv(channel)
        clock = 15 * 60_000L
        providers.sevenTv = emptyList()
        assertTrue(emotes.retryMissing())
        clock = 16 * 60_000L
        val calls = providers.calls

        emotes.refreshChannel(channel)

        assertEquals("FFZ and BTTV asked again", calls + 2, providers.calls)
    }

    /** What 7TV says about the sets, changed by the tests; null while it does not answer. */
    private class FakeSets : SevenTvSetApi {
        var updatedAt: String? = "1970-01-01T00:00:00Z"
        var emoteCount: Int? = 1
        val asked = mutableListOf<List<String>>()

        var onAsked: () -> Unit = {}
        var setOf: (channelId: String) -> String = { "set-$it" }

        /** While set, the answer waits for it. */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun activeSets(channelIds: Collection<String>): Map<String, SevenTvSetState> {
            asked += channelIds.toList()
            onAsked()
            gate?.await()
            val at = updatedAt ?: throw IOException("7TV is down")
            return channelIds.associateWith { SevenTvSetState(setOf(it), at, emoteCount) }
        }
    }

    @Test
    fun onlyAChangedSevenTvSetIsOutdated() = runTest {
        val sets = FakeSets()
        val emotes = EmoteRepository(twitch, providers, sevenTvSetApi = sets) { clock }
        clock = settled
        emotes.loadChannel(channel, userId = null)
        emotes.loadChannel("2", userId = null)
        assertEquals(emptySet<String>(), emotes.outdatedSevenTv()?.keys)
        assertEquals("one question for both", setOf(channel, "2"), sets.asked.last().toSet())

        sets.updatedAt = "2"
        emotes.refreshSevenTv("2")
        assertEquals(setOf(channel), emotes.outdatedSevenTv()?.keys)

        emotes.refreshSevenTv(channel)
        assertEquals(emptySet<String>(), emotes.outdatedSevenTv()?.keys)
    }

    /** Read after the emotes, the new state would hide for good that they are the old ones. */
    @Test
    fun theStateOfASetIsReadBeforeItsEmotes() = runTest {
        val sets = FakeSets()
        val emotes = EmoteRepository(twitch, providers, sevenTvSetApi = sets) { clock }
        emotes.loadChannel(channel, userId = null)
        providers.sevenTvChannelCalls = 0
        var emotesAskedBefore = -1
        sets.onAsked = { emotesAskedBefore = providers.sevenTvChannelCalls }
        emotes.refreshSevenTv(channel)
        assertEquals(0, emotesAskedBefore)
        assertEquals(1, providers.sevenTvChannelCalls)
    }

    @Test
    fun aNewChannelsEmotesAreAskedForWithoutWaitingForTheStateOfItsSet() = runTest {
        val sets = FakeSets().apply { gate = CompletableDeferred() }
        val emotes = EmoteRepository(twitch, providers, sevenTvSetApi = sets) { clock }
        clock = settled
        launch { emotes.loadChannel(channel, userId = null) }
        runCurrent()
        assertEquals(1, providers.sevenTvChannelCalls)
        sets.gate?.complete(Unit)
        runCurrent()
        assertEquals("the state counts all the same", emptySet<String>(), emotes.outdatedSevenTv()?.keys)
    }

    /** Its state may be from after the emotes and would hide that they are the old ones. */
    @Test
    fun aNewChannelsSetThatJustChangedIsAskedForAgain() = runTest {
        val sets = FakeSets().apply { updatedAt = firstChange }
        val emotes = EmoteRepository(twitch, providers, sevenTvSetApi = sets) { clock }
        emotes.loadChannel(channel, userId = null)
        val outdated = emotes.outdatedSevenTv()!!
        assertEquals(setOf(channel), outdated.keys)
        emotes.refreshSevenTv(channel, outdated[channel])
        assertEquals("once", emptySet<String>(), emotes.outdatedSevenTv()?.keys)
    }

    @Test
    fun aNewChannelWithoutASevenTvSetIsNotAskedForAgain() = runTest {
        val sets = object : SevenTvSetApi {
            override suspend fun activeSets(channelIds: Collection<String>) = channelIds.associateWith { SevenTvSetState(null, null, null) }
        }
        providers.noSevenTvAccount = true
        val emotes = EmoteRepository(twitch, providers, sevenTvSetApi = sets) { clock }
        emotes.loadChannel(channel, userId = null)
        assertEquals(emptySet<String>(), emotes.outdatedSevenTv()?.keys)
    }

    @Test
    fun disabledDuringStatusCheckStopsFollowUpRequest() = runTest {
        val sets = FakeSets()
        val repo = EmoteRepository(twitch, providers, providersOn = { switchedOn }, sevenTvSetApi = sets) { clock }
        repo.loadChannel(channel, userId = null)
        providers.sevenTvChannelCalls = 0
        sets.onAsked = { switchedOn = switchedOn - EmoteProvider.SevenTv }
        repo.refreshSevenTv(channel)
        assertEquals(0, providers.sevenTvChannelCalls)
    }

    @Test
    fun channelRemovedDuringStatusCheckStopsFollowUpRequest() = runTest {
        val sets = FakeSets()
        val repo = EmoteRepository(twitch, providers, providersOn = { switchedOn }, sevenTvSetApi = sets) { clock }
        repo.loadChannel(channel, userId = null)
        providers.sevenTvChannelCalls = 0
        sets.onAsked = { repo.removeChannel(channel) }
        repo.refreshSevenTv(channel)
        assertEquals(0, providers.sevenTvChannelCalls)
    }

    @Test
    fun laterBatchesSkipRemovedChannelsAndStopWhenDisabled() = runTest {
        val sets = FakeSets()
        val repo = EmoteRepository(twitch, providers, providersOn = { switchedOn }, sevenTvSetApi = sets) { clock }
        val ids = (1..102).map { it.toString() }
        ids.forEach { repo.loadChannel(it, userId = null) }
        sets.asked.clear()
        var removed = ""
        sets.onAsked = {
            if (sets.asked.size == 1) {
                removed = (ids - sets.asked.first().toSet()).first()
                repo.removeChannel(removed)
            } else {
                switchedOn = switchedOn - EmoteProvider.SevenTv
            }
        }
        assertTrue(repo.outdatedSevenTv()!!.isEmpty())
        assertEquals(2, sets.asked.size)
        assertFalse(removed in sets.asked.flatten())
    }

    @Test
    fun aStateJustAskedForIsNotAskedForAgain() = runTest {
        val sets = FakeSets()
        val emotes = EmoteRepository(twitch, providers, sevenTvSetApi = sets) { clock }
        emotes.loadChannel(channel, userId = null)
        sets.updatedAt = "2"
        val outdated = emotes.outdatedSevenTv()!!
        sets.asked.clear()

        emotes.refreshSevenTv(channel, outdated[channel])

        assertTrue(sets.asked.isEmpty())
        assertEquals(emptySet<String>(), emotes.outdatedSevenTv()?.keys)
    }

    @Test
    fun aStateOfAnotherSetThanTheOneLoadedDoesNotCount() = runTest {
        val sets = FakeSets()
        val emotes = EmoteRepository(twitch, providers, sevenTvSetApi = sets) { clock }
        // Switched between the two answers.
        providers.sharedSevenTvSet = true
        emotes.loadChannel(channel, userId = null)
        assertEquals(setOf(channel), emotes.outdatedSevenTv()?.keys)
    }

    @Test
    fun globalEmotesAskedForTwiceAtOnceAreLoadedOnce() = runTest {
        launch { emotes.loadGlobal() }
        launch { emotes.loadGlobal() }
        runCurrent()
        assertEquals("FFZ, BTTV and 7TV", 3, providers.calls)
    }

    @Test
    fun aSetWhoseStateWasNotToldIsOutdatedOnce() = runTest {
        val sets = FakeSets().apply { updatedAt = null }
        val emotes = EmoteRepository(twitch, providers, sevenTvSetApi = sets) { clock }
        providers.sevenTv = listOf("peepoHappy")
        emotes.loadChannel(channel, userId = null)
        assertEquals("its emotes are there all the same", EmoteProvider.SevenTv, emotes.lookup(channel, "peepoHappy")?.provider)
        assertNull("no answer is not the same as no change", emotes.outdatedSevenTv())

        sets.updatedAt = "1"
        assertEquals(setOf(channel), emotes.outdatedSevenTv()?.keys)
        emotes.refreshSevenTv(channel)
        assertEquals(emptySet<String>(), emotes.outdatedSevenTv()?.keys)
    }

    @Test
    fun sevenTvIsNotAskedAboutSetsWhileItIsOffOrTheChannelIsGone() = runTest {
        val sets = FakeSets()
        val emotes = EmoteRepository(twitch, providers, providersOn = { switchedOn }, sevenTvSetApi = sets) { clock }
        emotes.loadChannel(channel, userId = null)
        sets.asked.clear()

        switchedOn = switchedOn - EmoteProvider.SevenTv
        emotes.outdatedSevenTv()
        switchedOn = EmoteProvider.entries.toSet()
        emotes.removeChannel(channel)
        emotes.outdatedSevenTv()

        assertTrue(sets.asked.isEmpty())
    }

    @Test
    fun aChannelEmoteBeatsAGlobalOne() = runTest {
        providers.sevenTv = listOf("catJAM")
        emotes.loadGlobal()
        providers.sevenTv = emptyList()
        providers.bttv = listOf("catJAM")
        emotes.loadChannel(channel, userId = null)

        assertEquals(EmoteProvider.Bttv, emotes.lookup(channel, "catJAM")?.provider)
        assertEquals("elsewhere the global one still stands", EmoteProvider.SevenTv, emotes.lookup(null, "catJAM")?.provider)
    }

    // ---- the lists of the last start --------------------------------------------------------

    @get:Rule val folder = TemporaryFolder()

    @Test
    fun theNextStartHasTheEmotesBeforeAnyProviderAnswers() = runTest {
        val files = EmoteListFiles(folder.root)
        providers.bttv = listOf("catJAM")
        providers.sevenTv = listOf("peepoHappy")
        EmoteRepository(twitch, providers, trouble, files = files).run {
            loadGlobal()
            loadChannel(channel, userId = null)
        }

        val nextStart = EmoteRepository(twitch, FakeProviders(), trouble, files = files)
        assertTrue(nextStart.restoreChannel(channel))
        assertEquals(EmoteProvider.Bttv, nextStart.lookup(channel, "catJAM")?.provider)

        nextStart.removeChannel(channel)
        assertFalse("a removed channel's list is gone", EmoteRepository(twitch, providers, trouble, files = files).restoreChannel(channel))
    }

    /** Long enough after [firstChange] for it to count as settled. */
    private val settled = 60 * 60_000L

    private val firstChange = "1970-01-01T00:00:00.000+00:00"
    private val secondChange = "1970-01-01T00:01:00.000+00:00"
    private val sets = FakeSets().apply { updatedAt = firstChange }

    /** The app started again, with the lists of the last time and nothing in memory. */
    private fun restarted(files: EmoteListFiles = EmoteListFiles(folder.root)) =
        EmoteRepository(twitch, providers, trouble, providersOn = { switchedOn }, files = files, sevenTvSetApi = sets) { clock }

    /** A first start with [emotes] in the set; the counts begin after it. */
    private suspend fun startOnceWith(vararg emotes: String) {
        clock += 60 * 60_000L
        providers.sevenTv = emotes.toList()
        restarted().loadChannel(channel, userId = null)
        providers.sevenTvChannelCalls = 0
        sets.asked.clear()
    }

    private fun pushAdding(name: String) =
        SevenTvEvent.EmoteSetUpdate("set-$channel", "someone", added = listOf(sevenTvEmote(name)), removed = emptyList(), renamed = emptyList())

    @Test
    fun aStartKeepsAnUnchangedSevenTvSetAndSubscribesToIt() = runTest {
        startOnceWith("peepoHappy")

        val next = restarted()
        providers.bttv = listOf("catJAM")
        next.loadChannel(channel, userId = null)

        assertEquals(0, providers.sevenTvChannelCalls)
        assertEquals(EmoteProvider.SevenTv, next.lookup(channel, "peepoHappy")?.provider)
        assertEquals("the others are loaded as before", EmoteProvider.Bttv, next.lookup(channel, "catJAM")?.provider)
        assertFalse(next.waitingForProvider.value)
        assertEquals(
            setOf(SevenTvSubscription.ofObject("emote_set.update", "set-$channel"), SevenTvSubscription.ofObject("user.update", "user-$channel")),
            next.sevenTvSubscriptions(),
        )
        assertEquals(emptySet<String>(), next.outdatedSevenTv()?.keys)
        restarted().loadChannel(channel, userId = null)
        assertEquals("nor at the start after", 0, providers.sevenTvChannelCalls)
    }

    @Test
    fun aStartLoadsASevenTvSetThatChanged() = runTest {
        startOnceWith("old")
        providers.sevenTv = listOf("new")
        sets.updatedAt = secondChange

        val next = restarted()
        next.loadChannel(channel, userId = null)

        assertNull(next.lookup(channel, "old"))
        assertTrue(next.lookup(channel, "new") != null)
        restarted().loadChannel(channel, userId = null)
        assertEquals("once", 1, providers.sevenTvChannelCalls)
    }

    @Test
    fun aStartLoadsTheSetTheChannelSwitchedTo() = runTest {
        startOnceWith("old")
        providers.sevenTv = listOf("new")
        providers.sharedSevenTvSet = true
        sets.setOf = { "shared-set" }

        val next = restarted()
        next.loadChannel(channel, userId = null)

        assertNull(next.lookup(channel, "old"))
        assertTrue(next.lookup(channel, "new") != null)
        assertEquals(listOf(channel), next.channelsForSevenTvSet("shared-set"))
    }

    /** E.g. an emote added and taken out again while the app was closed. */
    @Test
    fun aNewStateWithTheSameEmotesIsKeptToo() = runTest {
        startOnceWith("peepoHappy")
        sets.updatedAt = secondChange
        restarted().loadChannel(channel, userId = null)
        restarted().loadChannel(channel, userId = null)
        assertEquals(1, providers.sevenTvChannelCalls)
    }

    @Test
    fun withoutAnAnswerAboutTheSetItIsLoadedInFull() = runTest {
        startOnceWith("old")
        providers.sevenTv = listOf("new")
        sets.updatedAt = null

        val next = restarted()
        next.loadChannel(channel, userId = null)

        assertEquals(1, providers.sevenTvChannelCalls)
        assertTrue(next.lookup(channel, "new") != null)
    }

    @Test
    fun whileSevenTvIsDownTheKeptSetStaysAndIsCheckedAgainLater() = runTest {
        startOnceWith("peepoHappy")
        sets.updatedAt = null
        providers.sevenTv = null
        val next = restarted()
        providers.bttv = listOf("catJAM")
        next.loadChannel(channel, userId = null)
        assertTrue(next.lookup(channel, "peepoHappy") != null)
        assertTrue(next.waitingForProvider.value)

        providers.sevenTvChannelCalls = 0
        sets.updatedAt = firstChange
        assertTrue(next.retryMissing())
        assertFalse(next.waitingForProvider.value)
        assertEquals("the set is still the kept one", 0, providers.sevenTvChannelCalls)
        assertEquals(listOf(channel), next.channelsForSevenTvSet("set-$channel"))
        restarted().loadChannel(channel, userId = null)
        assertEquals("BTTV's emotes were written without losing it", 0, providers.sevenTvChannelCalls)
    }

    @Test
    fun aPushedChangeIsLoadedInFullAtTheNextStart() = runTest {
        startOnceWith("old")
        val running = restarted()
        running.loadChannel(channel, userId = null)
        running.applySevenTvUpdate(channel, pushAdding("pushed"))
        // Writes the file with the pushed emote in it.
        clock += 16 * 60_000L
        providers.bttv = listOf("catJAM")
        running.refreshChannel(channel)
        assertEquals(0, providers.sevenTvChannelCalls)

        providers.sevenTv = listOf("old", "pushed", "unseen")
        sets.updatedAt = secondChange
        val next = restarted()
        next.loadChannel(channel, userId = null)

        assertEquals(1, providers.sevenTvChannelCalls)
        assertTrue(next.lookup(channel, "unseen") != null)
    }

    /** Another channel with the same set is subscribed already, so its change can come during the check. */
    @Test
    fun aChangePushedDuringTheCheckIsAppliedToTheKeptEmotes() = runTest {
        startOnceWith("old")
        val next = restarted()
        sets.onAsked = { next.noteSevenTvPush(pushAdding("pushed")) }
        next.loadChannel(channel, userId = null)

        assertEquals(0, providers.sevenTvChannelCalls)
        assertTrue(next.lookup(channel, "old") != null)
        assertTrue(next.lookup(channel, "pushed") != null)
    }

    @Test
    fun onceSevenTvAnsweredARefreshLoadsTheSetWhateverItsState() = runTest {
        startOnceWith("old")
        val next = restarted()
        next.loadChannel(channel, userId = null)
        providers.sevenTv = listOf("new")
        next.refreshSevenTv(channel)
        assertTrue(next.lookup(channel, "new") != null)
    }

    @Test
    fun aReloadByHandLoadsTheSetEvenIfItsFirstCheckFailed() = runTest {
        startOnceWith("old")
        sets.updatedAt = null
        providers.sevenTv = null
        val next = restarted()
        next.loadChannel(channel, userId = null)

        sets.updatedAt = firstChange
        providers.sevenTv = listOf("new")
        next.reload(listOf(channel), userId = null)
        assertTrue(next.lookup(channel, "new") != null)
    }

    @Test
    fun anUnchangedSetIsStillLoadedOnceAWeekAndAfterTheClockWentBack() = runTest {
        clock = 30 * 24 * 60 * 60_000L
        startOnceWith("peepoHappy")
        clock += 6 * 24 * 60 * 60_000L
        restarted().loadChannel(channel, userId = null)
        assertEquals(0, providers.sevenTvChannelCalls)

        clock += 24 * 60 * 60_000L
        restarted().loadChannel(channel, userId = null)
        assertEquals("counted from the last full load", 1, providers.sevenTvChannelCalls)
        restarted().loadChannel(channel, userId = null)
        assertEquals(1, providers.sevenTvChannelCalls)

        clock -= 60_000L
        restarted().loadChannel(channel, userId = null)
        assertEquals(2, providers.sevenTvChannelCalls)
    }

    @Test
    fun aSetWithANameTwiceIsKeptToo() = runTest {
        sets.emoteCount = 2
        startOnceWith("twice@1", "twice@2")
        restarted().loadChannel(channel, userId = null)
        assertEquals(0, providers.sevenTvChannelCalls)
    }

    @Test
    fun aListThatDoesNotFitTheStateOfItsSetIsLoadedAgain() = runTest {
        sets.emoteCount = 2
        startOnceWith("old")
        restarted().loadChannel(channel, userId = null)
        assertEquals(1, providers.sevenTvChannelCalls)
    }

    @Test
    fun aSetThatStillListsADeletedEmoteIsKeptToo() = runTest {
        providers.deleted = setOf("gone")
        sets.emoteCount = 2
        startOnceWith("peepoHappy", "gone")
        val next = restarted()
        next.loadChannel(channel, userId = null)
        assertEquals(0, providers.sevenTvChannelCalls)
        assertNull(next.lookup(channel, "gone"))
        assertTrue(next.lookup(channel, "peepoHappy") != null)
    }

    @Test
    fun aListWithAnEmoteItTellsNothingAboutIsLoadedAgain() = runTest {
        providers.unknown = setOf("later")
        sets.emoteCount = 2
        startOnceWith("peepoHappy", "later")
        restarted().loadChannel(channel, userId = null)
        assertEquals(1, providers.sevenTvChannelCalls)
    }

    /** 7TV does not count that as a change to the set. */
    @Test
    fun anEmoteDeletedFromSevenTvIsGoneAtTheNextStart() = runTest {
        sets.emoteCount = 2
        startOnceWith("peepoHappy", "deleted")
        providers.sevenTv = listOf("peepoHappy")
        sets.emoteCount = 1

        val next = restarted()
        next.loadChannel(channel, userId = null)
        assertNull(next.lookup(channel, "deleted"))
        assertTrue(next.lookup(channel, "peepoHappy") != null)

        restarted().loadChannel(channel, userId = null)
        assertEquals("once", 1, providers.sevenTvChannelCalls)
    }

    @Test
    fun anEmoteDeletedWhileTheAppRunsMakesTheSetOutdated() = runTest {
        startOnceWith("peepoHappy")
        val next = restarted()
        next.loadChannel(channel, userId = null)
        sets.emoteCount = 0
        assertEquals(setOf(channel), next.outdatedSevenTv()?.keys)
    }

    /** 7TV may still have sent the emotes from before the change. */
    @Test
    fun aSetLoadedRightAfterAChangeIsLoadedAgainAtTheNextStart() = runTest {
        startOnceWith("old")
        sets.updatedAt = "1970-01-01T00:55:00.000+00:00"
        restarted().loadChannel(channel, userId = null)

        providers.sevenTv = listOf("new")
        clock += 60 * 60_000L
        val next = restarted()
        next.loadChannel(channel, userId = null)
        assertTrue(next.lookup(channel, "new") != null)
        restarted().loadChannel(channel, userId = null)
        assertEquals("and kept from then on", 2, providers.sevenTvChannelCalls)
    }

    @Test
    fun aTimeOfChangeThatCannotBeReadIsNotReliedOn() = runTest {
        sets.updatedAt = "yesterday"
        startOnceWith("peepoHappy")
        restarted().loadChannel(channel, userId = null)
        assertEquals(1, providers.sevenTvChannelCalls)
    }

    @Test
    fun aSetWithoutEmotesIsAskedForAtEveryStart() = runTest {
        startOnceWith()
        restarted().loadChannel(channel, userId = null)
        assertEquals(1, providers.sevenTvChannelCalls)
    }

    @Test
    fun aChannelRemovedDuringTheCheckStaysGone() = runTest {
        startOnceWith("peepoHappy")
        val files = EmoteListFiles(folder.root)
        val next = restarted(files)
        sets.onAsked = { next.removeChannel(channel) }
        next.loadChannel(channel, userId = null)

        assertEquals(0, next.loadedCount())
        assertTrue(next.sevenTvSubscriptions().isEmpty())
        assertNull(files.read(channel))
    }

    /** A logout clears everything while the check runs; the next login checks for itself. */
    @Test
    fun aCheckFromBeforeALogoutChangesNothing() = runTest {
        startOnceWith("peepoHappy")
        val next = restarted()
        sets.onAsked = {
            sets.onAsked = {}
            next.clear()
        }
        next.loadChannel(channel, userId = null)
        assertEquals(0, next.loadedCount())
        assertTrue(next.sevenTvSubscriptions().isEmpty())

        next.loadChannel(channel, userId = null)
        assertTrue(next.lookup(channel, "peepoHappy") != null)
        assertEquals(0, providers.sevenTvChannelCalls)
        assertEquals(listOf(channel), next.channelsForSevenTvSet("set-$channel"))
    }

    @Test
    fun aStartAsksAboutManySetsTogether() = runTest {
        clock += 60 * 60_000L
        val ids = (1..20).map { "$it" }
        providers.sevenTv = listOf("peepoHappy")
        restarted().run { ids.forEach { loadChannel(it, userId = null) } }
        providers.sevenTvChannelCalls = 0
        sets.asked.clear()

        val gate = CompletableDeferred<Unit>()
        sets.gate = gate
        val next = restarted()
        val loads = ids.map { id -> launch { next.loadChannel(id, userId = null) } }
        runCurrent()
        // The one whose request runs is left; the others still get their answer.
        loads.first().cancel()
        gate.complete(Unit)
        loads.forEach { it.join() }

        assertEquals("the first alone, then the rest", listOf(1, 19), sets.asked.map { it.size })
        assertEquals(0, providers.sevenTvChannelCalls)
        assertEquals(19, next.sevenTvSubscriptions().count { it.type == "emote_set.update" })
    }

    // ---- a provider that does not answer ------------------------------------------------------

    @Test
    fun aProviderThatIsDownKeepsTheEmotesItHadLastTime() = runTest {
        providers.bttv = listOf("susge")
        providers.sevenTv = listOf("catJAM")
        emotes.loadChannel(channel, userId = null)

        providers.bttv = null
        providers.sevenTv = listOf("catJAM", "peepoHappy")
        emotes.loadChannel(channel, userId = null)

        assertEquals("BTTV said nothing at all", EmoteProvider.Bttv, emotes.lookup(channel, "susge")?.provider)
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "peepoHappy")?.provider)
    }

    @Test
    fun aProviderThatAnswersWithNothingLosesItsEmotes() = runTest {
        providers.bttv = listOf("susge")
        emotes.loadChannel(channel, userId = null)
        providers.bttv = emptyList()
        emotes.loadChannel(channel, userId = null)

        assertNull("the channel really has no BTTV emotes any more", emotes.lookup(channel, "susge"))
    }

    @Test
    fun aProviderThatIsUnreachableIsNamedOnce() = runTest {
        val said = mutableListOf<String>()
        val watching = launch { trouble.unreachable.collect { said += it } }
        runCurrent()

        providers.ffz = null
        providers.sevenTv = null
        emotes.loadChannel(channel, userId = null)
        emotes.loadChannel("other", userId = null)
        runCurrent()

        assertEquals(
            "a second channel runs into the same outage and says nothing about it",
            setOf(EmoteProvider.Ffz.label, EmoteProvider.SevenTv.label),
            said.toSet(),
        )
        watching.cancel()
    }

    // ---- coming back to a provider that was away -----------------------------------------------

    @Test
    fun onlyTheProviderThatWasSilentIsAskedAgain() = runTest {
        providers.ffz = null
        providers.bttv = listOf("susge")
        emotes.loadChannel(channel, userId = null)
        val afterFirst = providers.calls

        providers.ffz = listOf("pepeD")
        assertTrue(emotes.retryMissing())
        assertEquals("BTTV and 7TV answered and are left alone", afterFirst + 1, providers.calls)
        assertEquals(EmoteProvider.Ffz, emotes.lookup(channel, "pepeD")?.provider)
        assertEquals("what was already there stays", EmoteProvider.Bttv, emotes.lookup(channel, "susge")?.provider)
    }

    @Test
    fun aRetryDoesNotAskForTheFollowerEmotesAgain() = runTest {
        twitch.follower = listOf("channelSmile")
        providers.ffz = null
        emotes.loadChannel(channel, userId = "me")
        val asked = twitch.followerAsked

        providers.ffz = listOf("pepeD")
        emotes.retryMissing()
        assertEquals(asked, twitch.followerAsked)
        assertEquals("what the first load brought stays", EmoteProvider.Twitch, emotes.lookupOwnTwitch(channel, "channelSmile")?.provider)
    }

    @Test
    fun followerEmotesTwitchDidNotAnswerForAreAskedForAgain() = runTest {
        twitch.follower = listOf("channelSmile")
        twitch.followerFails = IOException("Unable to resolve host")
        emotes.loadChannel(channel, userId = "me")
        val askedAgainWhileOnScreen = emotes.waitingForProvider.value

        twitch.followerFails = null
        val providerCalls = providers.calls
        emotes.retryMissing()
        assertEquals(EmoteProvider.Twitch, emotes.lookupOwnTwitch(channel, "channelSmile")?.provider)
        assertTrue(askedAgainWhileOnScreen)
        assertEquals("the others answered and are left alone", providerCalls, providers.calls)
        assertFalse(emotes.waitingForProvider.value)

        val asked = twitch.followerAsked
        emotes.retryMissing()
        assertEquals(asked, twitch.followerAsked)
    }

    /** An older login lacks the permission to tell whom the user follows. */
    @Test
    fun followerEmotesTwitchRefusesAreNotAskedForAgain() = runTest {
        twitch.follower = listOf("channelSmile")
        twitch.followsFails = HttpException(401, """{"message":"Missing scope: user:read:follows"}""")
        emotes.loadChannel(channel, userId = "me")

        val asked = twitch.followerAsked
        emotes.retryMissing()
        assertEquals(asked, twitch.followerAsked)
        assertFalse(emotes.waitingForProvider.value)
    }

    @Test
    fun missingFollowerEmotesAreNotAskedForOnceTheAccountOrTheChannelIsGone() = runTest {
        twitch.followerFails = IOException("Unable to resolve host")
        emotes.loadChannel(channel, userId = "me")
        emotes.clearAccountEmotes()
        emotes.loadChannel("2", userId = "other")
        emotes.removeChannel("2")

        val asked = twitch.followerAsked
        emotes.retryMissing()
        assertEquals(asked, twitch.followerAsked)
        assertFalse(emotes.waitingForProvider.value)
    }

    @Test
    fun nothingIsAskedAgainWhileEveryProviderHasAnswered() = runTest {
        emotes.loadGlobal()
        emotes.loadChannel(channel, userId = null)
        val afterFirst = providers.calls

        assertFalse(emotes.waitingForProvider.value)
        assertFalse(emotes.retryMissing())
        assertEquals(afterFirst, providers.calls)
    }

    @Test
    fun theAppStopsAskingOnceTheProviderIsBack() = runTest {
        providers.sevenTv = null
        emotes.loadChannel(channel, userId = null)
        assertTrue(emotes.waitingForProvider.value)

        providers.sevenTv = listOf("catJAM")
        emotes.retryMissing()
        assertFalse(emotes.waitingForProvider.value)
    }

    @Test
    fun theChatIsToldToBuildItsMessagesAgainWhenEmotesArriveLate() = runTest {
        val rebuilds = mutableListOf<Map<String?, Long>>()
        val watching = launch { emotes.arrived.collect { if (it.isNotEmpty()) rebuilds += it } }
        runCurrent()

        providers.ffz = null
        emotes.loadChannel(channel, userId = null)
        runCurrent()
        assertEquals("the first answer brings the other providers' emotes", 1, rebuilds.size)

        emotes.loadChannel(channel, userId = null)
        runCurrent()
        assertEquals("nothing new while FFZ is still away", 1, rebuilds.size)

        providers.ffz = listOf("pepeD")
        emotes.retryMissing()
        runCurrent()
        assertEquals(2, rebuilds.size)
        watching.cancel()
    }

    @Test
    fun aMessageBuiltBeforeTheChannelsFirstLoadStaysRebuildable() = runTest {
        emotes.loadGlobal()
        assertFalse("the channel's emotes are still on their way", emotes.complete(channel))

        emotes.loadChannel(channel, userId = null)
        assertFalse("no provider is owed", emotes.waitingForProvider.value)
    }

    @Test
    fun aMessageIsOnlyKeptRebuildableWhileAProviderOwesEmotes() = runTest {
        providers.ffz = null
        emotes.loadChannel(channel, userId = null)
        assertFalse(emotes.complete(channel))
        assertFalse("nor have the global emotes been asked for yet", emotes.complete(null))

        providers.ffz = emptyList()
        emotes.retryMissing()
        emotes.loadGlobal()
        assertFalse("no provider is owed", emotes.waitingForProvider.value)
    }

    // ---- a provider that takes its time -------------------------------------------------------

    /** Lets [ms] pass, about as long as a provider that hangs is waited for. */
    private fun TestScope.pass(ms: Long = 3_000) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun picture(word: String, of: EmoteRepository = emotes) = of.lookup(channel, word)?.provider

    @Test
    fun aProviderThatHangsDoesNotHoldUpTheEmotesOfTheOthers() = runTest {
        providers.sevenTv = listOf("catJAM")
        providers.ffz = listOf("pepeD")
        providers.bttv = listOf("susge")
        providers.bttvGate = CompletableDeferred()
        val load = launch { emotes.loadChannel(channel, userId = null) }
        pass()
        assertEquals(EmoteProvider.SevenTv, picture("catJAM"))
        assertEquals(EmoteProvider.Ffz, picture("pepeD"))
        assertEquals("both at once", 1L, emotes.revision(channel))
        assertFalse("a message built now is built again", emotes.complete(channel))

        providers.bttvGate!!.complete(Unit)
        load.join()
        assertEquals(EmoteProvider.Bttv, picture("susge"))
        assertEquals("the messages are told", 2L, emotes.revision(channel))
        assertEquals("each provider once", 3, providers.calls)
    }

    @Test
    fun aProviderThatHangsDoesNotHoldUpTheGlobalEmotesOfTheOthers() = runTest {
        providers.sevenTv = listOf("catJAM")
        providers.bttv = listOf("susge")
        providers.bttvGlobalGate = CompletableDeferred()
        val load = launch { emotes.loadGlobal() }
        pass()
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(null, "catJAM")?.provider)
        assertFalse(emotes.complete(null))

        providers.bttvGlobalGate!!.complete(Unit)
        load.join()
        assertEquals(EmoteProvider.Bttv, emotes.lookup(null, "susge")?.provider)
        assertTrue(emotes.complete(null))
    }

    @Test
    fun twitchNotAnsweringDoesNotHoldUpTheEmotesOfTheChannel() = runTest {
        providers.sevenTv = listOf("catJAM")
        twitch.channelEmotesGate = CompletableDeferred()
        val load = launch { emotes.loadChannel(channel, userId = "user") }
        pass()
        assertEquals(EmoteProvider.SevenTv, picture("catJAM"))
        twitch.channelEmotesGate!!.complete(Unit)
        load.join()
        assertEquals("nothing new", 1L, emotes.revision(channel))
    }

    /** Every change draws the chat again, so a load at the usual speed makes one. */
    @Test
    fun aLoadAtTheUsualSpeedShowsAllEmotesAtOnce() = runTest {
        val channels = (1..10).map { "$it" }
        providers.sevenTv = listOf("catJAM")
        providers.bttv = listOf("susge")
        providers.bttvGate = CompletableDeferred()
        channels.forEach { launch { emotes.loadChannel(it, userId = null) } }
        pass(2_400)
        assertTrue(emotes.arrived.value.isEmpty())
        providers.bttvGate!!.complete(Unit)
        pass()
        assertEquals(channels.associateWith { 1L }, emotes.arrived.value)
    }

    @Test
    fun aNameOfSeveralProvidersChangesOnceAndToTheRightOne() = runTest {
        providers.ffz = listOf("susge")
        providers.bttv = listOf("susge", "catJAM")
        providers.sevenTv = listOf("susge", "catJAM")
        providers.ffzGate = CompletableDeferred()
        providers.bttvGate = CompletableDeferred()
        val seen = mutableListOf<EmoteProvider?>()
        val watching = launch { emotes.arrived.collect { seen += picture("susge") } }
        val load = launch { emotes.loadChannel(channel, userId = null) }
        pass()
        providers.bttvGate!!.complete(Unit)
        pass()
        providers.ffzGate!!.complete(Unit)
        load.join()
        runCurrent()

        assertEquals(listOf(null, EmoteProvider.SevenTv, EmoteProvider.Ffz), seen.distinct())
        assertEquals(EmoteProvider.Bttv, picture("catJAM"))
        watching.cancel()
    }

    @Test
    fun ofTheAnswersThatAreInTheStrongerProviderShows() = runTest {
        providers.bttv = listOf("susge")
        providers.sevenTv = listOf("susge")
        providers.ffzGate = CompletableDeferred()
        val load = launch { emotes.loadChannel(channel, userId = null) }
        pass()
        assertEquals(EmoteProvider.Bttv, picture("susge"))
        load.cancelAndJoin()
    }

    @Test
    fun aSevenTvChangeWhileAnotherProviderHangsIsKept() = runTest {
        providers.sevenTv = listOf("catJAM", "old", "gone")
        providers.bttvGate = CompletableDeferred()
        val load = launch { emotes.loadChannel(channel, userId = null) }
        pass()
        val push = pushTo("set-$channel", added = listOf("peepoHappy"), removed = listOf("gone"))
            .copy(renamed = listOf(sevenTvEmote("old") to sevenTvEmote("old").copy(name = "new")))
        emotes.noteSevenTvPush(push)
        emotes.applySevenTvUpdate(channel, push)

        providers.bttvGate!!.complete(Unit)
        load.join()
        assertEquals(setOf("catJAM", "peepoHappy", "new"), emotes.available(channel).map { it.name }.toSet())
    }

    @Test
    fun aSetSwitchedWhileAnotherProviderHangsDoesNotComeBack() = runTest {
        providers.sevenTv = listOf("old")
        providers.sevenTvGate = CompletableDeferred()
        providers.bttvGate = CompletableDeferred()
        val load = launch { emotes.loadChannel(channel, userId = null) }
        pass()
        val slow = providers.sevenTvGate!!
        providers.sevenTvGate = null
        providers.sevenTv = emptyList()
        emotes.refreshSevenTv(channel)
        slow.complete(Unit)
        pass()
        assertNull(picture("old"))
        load.cancelAndJoin()
    }

    @Test
    fun aChannelRemovedOrAddedAgainWhileAProviderHangsGetsNothingOfTheOldLoad() = runTest {
        providers.sevenTv = listOf("old")
        providers.sevenTvGate = CompletableDeferred()
        providers.bttvGate = CompletableDeferred()
        launch { emotes.loadChannel(channel, userId = null) }
        pass()
        emotes.removeChannel(channel)
        val answer = providers.sevenTvGate!!
        val again = CompletableDeferred<Unit>()
        providers.sevenTvGate = again
        providers.sevenTv = listOf("new")
        launch { emotes.loadChannel(channel, userId = null) }
        answer.complete(Unit)
        pass()
        assertNull(picture("old"))
        again.complete(Unit)
        pass()
        assertEquals(EmoteProvider.SevenTv, picture("new"))
        providers.bttvGate!!.complete(Unit)
        pass()
        assertNull(picture("old"))
        assertEquals(EmoteProvider.SevenTv, picture("new"))
    }

    @Test
    fun aLogoutWhileAProviderHangsLeavesNoEmotes() = runTest {
        providers.sevenTv = listOf("catJAM")
        providers.sevenTvGate = CompletableDeferred()
        providers.bttvGate = CompletableDeferred()
        launch { emotes.loadChannel(channel, userId = null) }
        pass()
        emotes.clear()
        providers.sevenTvGate!!.complete(Unit)
        pass()
        assertEquals(0, emotes.loadedCount())
        providers.bttvGate!!.complete(Unit)
        pass()
        assertEquals(0, emotes.loadedCount())
    }

    @Test
    fun aProviderSwitchedOffWhileAnotherHangsIsGoneAtOnceAndHidesNothing() = runTest {
        providers.sevenTv = listOf("catJAM")
        providers.bttv = listOf("catJAM")
        providers.bttvGate = CompletableDeferred()
        providers.ffzGate = CompletableDeferred()
        launch { emotes.loadChannel(channel, userId = null) }
        pass()
        assertEquals(EmoteProvider.SevenTv, picture("catJAM"))
        switchedOn = switchedOn - EmoteProvider.SevenTv
        assertNull(picture("catJAM"))
        providers.bttvGate!!.complete(Unit)
        pass()
        assertEquals(EmoteProvider.Bttv, picture("catJAM"))
        providers.ffzGate!!.complete(Unit)
        pass()
        assertFalse(emotes.waitingForProvider.value)
    }

    @Test
    fun whatShowedBeforeAProviderFailedIsThereAtTheNextStart() = runTest {
        providers.sevenTv = listOf("catJAM")
        providers.bttv = null
        providers.bttvGate = CompletableDeferred()
        providers.bttvGlobalGate = CompletableDeferred()
        val first = restarted()
        launch { first.loadChannel(channel, userId = null) }
        launch { first.loadGlobal() }
        pass()
        assertFalse("not before all are through", restarted().restoreChannel(channel))
        providers.bttvGate!!.complete(Unit)
        providers.bttvGlobalGate!!.complete(Unit)
        pass()

        val files = EmoteListFiles(folder.root)
        assertEquals(setOf("catJAM"), files.read(channel)?.emotes?.sevenTv?.keys)
        assertEquals(setOf("catJAM"), files.read(EmoteListFiles.GLOBAL)?.emotes?.sevenTv?.keys)
    }

    /** An account switch starts the global load over. */
    @Test
    fun whatALoadShowedBeforeItWasCancelledIsKeptByTheNextOne() = runTest {
        providers.sevenTv = listOf("catJAM")
        providers.bttvGlobalGate = CompletableDeferred()
        val first = restarted()
        val cancelled = launch { first.loadGlobal() }
        pass()
        cancelled.cancelAndJoin()
        providers.bttvGlobalGate = null
        first.loadGlobal()
        assertEquals(setOf("catJAM"), EmoteListFiles(folder.root).read(EmoteListFiles.GLOBAL)?.emotes?.sevenTv?.keys)
    }

    @Test
    fun aKeptListIsNotOverwrittenWhileAProviderHangs() = runTest {
        providers.ffz = listOf("pepeD")
        startOnceWith("catJAM", "peepoHappy")
        val files = EmoteListFiles(folder.root)
        val file = folder.root.resolve("$channel.tsv.gz")
        val kept = file.readBytes()

        providers.bttv = listOf("susge")
        providers.ffz = null
        providers.ffzGate = CompletableDeferred()
        providers.sevenTvGate = CompletableDeferred()
        val next = restarted(files)
        launch { next.loadChannel(channel, userId = null) }
        pass()
        assertEquals("BTTV had none", EmoteProvider.Bttv, picture("susge", next))
        assertEquals(EmoteProvider.SevenTv, picture("peepoHappy", next))
        assertTrue(kept.contentEquals(file.readBytes()))
        providers.ffzGate!!.complete(Unit)
        providers.sevenTvGate!!.complete(Unit)
        pass()
        assertEquals(setOf("pepeD", "susge", "catJAM", "peepoHappy"), files.read(channel)?.emotes?.byName?.keys)
    }

    /** The other load writes the channel's file with what shows by then. */
    @Test
    fun anUnfinishedSevenTvListIsLoadedInFullAtTheNextStart() = runTest {
        clock += settled
        providers.sevenTv = listOf("catJAM")
        providers.bttv = listOf("susge")
        providers.ffzGate = CompletableDeferred()
        val first = restarted()
        val killed = launch { first.loadChannel(channel, userId = null) }
        pass()
        first.loadChannel(channel, userId = null, wanted = setOf(EmoteProvider.Bttv))
        killed.cancelAndJoin()
        providers.ffzGate = null

        val kept = EmoteListFiles(folder.root).read(channel)!!
        assertEquals(setOf("catJAM"), kept.emotes.sevenTv.keys)
        assertNull(kept.sevenTv)
        providers.sevenTvChannelCalls = 0
        restarted().loadChannel(channel, userId = null)
        assertEquals(1, providers.sevenTvChannelCalls)
    }

    // ---- when it is worth asking again --------------------------------------------------------

    /** Opening the app asks again, and the connection that comes right after it does too. */
    @Test
    fun askingAgainTwiceAtOnceAsksNobodyTwice() = runTest {
        val channels = (1..10).map { "$it" }
        providers.bttv = null
        providers.sevenTv = null
        twitch.followerFails = IOException("no network")
        emotes.loadGlobal()
        channels.forEach { emotes.loadChannel(it, userId = "user") }

        providers.bttv = listOf("susge")
        providers.sevenTv = listOf("catJAM")
        twitch.followerFails = null
        twitch.channelEmotesGate = CompletableDeferred()
        providers.bttvGate = CompletableDeferred()
        providers.bttvGlobalGate = CompletableDeferred()
        val before = providers.calls
        val asked = twitch.followerAsked
        repeat(3) { launch { emotes.retryMissing() } }
        runCurrent()
        providers.bttvGate!!.complete(Unit)
        providers.bttvGlobalGate!!.complete(Unit)
        runCurrent()
        twitch.channelEmotesGate!!.complete(Unit)
        runCurrent()
        assertEquals("two providers for each channel and the global emotes", 22, providers.calls - before)
        assertEquals(10, twitch.followerAsked - asked)
        assertFalse(emotes.waitingForProvider.value)
    }

    @Test
    fun askingAgainLeavesALoadThatRunsAlone() = runTest {
        providers.sevenTv = null
        emotes.loadGlobal()
        emotes.loadChannel(channel, userId = null)
        val before = providers.calls
        providers.sevenTv = listOf("catJAM")
        providers.bttvGate = CompletableDeferred()
        providers.bttvGlobalGate = CompletableDeferred()
        val reload = launch { emotes.reload(listOf(channel), userId = null) }
        runCurrent()
        emotes.retryMissing()
        providers.bttvGate!!.complete(Unit)
        providers.bttvGlobalGate!!.complete(Unit)
        reload.join()
        assertEquals("only the reload asked", 6, providers.calls - before)
    }

    @Test
    fun aRetryThatWasCancelledCanBeRepeated() = runTest {
        providers.bttv = null
        emotes.loadChannel(channel, userId = null)
        providers.bttv = listOf("susge")
        providers.bttvGate = CompletableDeferred()
        val cancelled = launch { emotes.retryMissing() }
        runCurrent()
        cancelled.cancelAndJoin()
        providers.bttvGate = null
        assertTrue(emotes.retryMissing())
        assertEquals(EmoteProvider.Bttv, picture("susge"))
    }

    @Test
    fun globalEmotesThatHangDoNotHoldUpTheRetryOfTheChannels() = runTest {
        providers.bttv = null
        emotes.loadGlobal()
        emotes.loadChannel(channel, userId = null)
        providers.bttv = listOf("susge")
        providers.bttvGlobalGate = CompletableDeferred()
        val retry = launch { emotes.retryMissing() }
        runCurrent()
        assertEquals(EmoteProvider.Bttv, picture("susge"))
        retry.cancelAndJoin()
    }

    @Test
    fun aChannelThatJustLoadedIsNotAskedAgain() = runTest {
        emotes.loadChannel(channel, userId = null)
        val afterFirst = providers.calls

        emotes.refreshChannel(channel)
        assertEquals("nothing can have changed in a minute", afterFirst, providers.calls)

        clock += 16 * 60_000L
        emotes.refreshChannel(channel)
        assertTrue(providers.calls > afterFirst)
    }

    /** Opening the app refreshes every channel while its first load still runs. */
    @Test
    fun aChannelStillLoadingForTheFirstTimeIsNotAskedTwice() = runTest {
        providers.bttvGate = CompletableDeferred()
        val first = launch { emotes.loadChannel(channel, userId = null) }
        runCurrent()
        launch { emotes.refreshChannel(channel) }
        runCurrent()
        providers.bttvGate!!.complete(Unit)
        first.join()
        assertEquals("each provider once", 3, providers.calls)
    }

    @Test
    fun aChannelWhoseLoadFailedIsAskedAgainAtOnce() = runTest {
        providers.sevenTv = null
        emotes.loadChannel(channel, userId = null)
        val afterFirst = providers.calls

        providers.sevenTv = listOf("catJAM")
        emotes.refreshChannel(channel)
        assertTrue("a failed load leaves no mark", providers.calls > afterFirst)
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "catJAM")?.provider)
    }

    @Test
    fun theGlobalEmotesAreOnlyFetchedOnceTheyAreAllThere() = runTest {
        providers.sevenTv = null
        emotes.loadGlobal()
        val afterFirst = providers.calls

        providers.sevenTv = listOf("catJAM")
        emotes.loadGlobal()
        assertTrue("one of them had not answered", providers.calls > afterFirst)
        val afterSecond = providers.calls

        emotes.loadGlobal()
        assertEquals("now they are all in", afterSecond, providers.calls)
    }

    // ---- what the picker and the autocomplete are handed ---------------------------------------

    @Test
    fun twitchEmotesWinANameFromTheChannel() = runTest {
        twitch.own = listOf("Kappa")
        providers.sevenTv = listOf("Kappa", "catJAM")
        emotes.loadTwitchUserEmotes("me")
        emotes.loadChannel(channel, userId = null)

        val available = emotes.available(channel).associateBy { it.name }
        assertEquals(EmoteProvider.Twitch, available["Kappa"]?.provider)
        assertEquals(EmoteProvider.SevenTv, available["catJAM"]?.provider)
    }

    @Test
    fun twitchSmileysAreNamedTheWayTheyAreTyped() = runTest {
        twitch.own = listOf("""\:-?\)""", """\&lt\;3""", "Kappa")
        emotes.loadTwitchUserEmotes("me")

        assertEquals(setOf(":)", "<3", "Kappa"), emotes.available(null).map { it.name }.toSet())
        assertEquals("""twitch-\:-?\)""", emotes.lookupOwnTwitch(null, ":)")?.id)
        assertEquals("the long form shows in our own message too", ":)", emotes.lookupOwnTwitch(null, ":-)")?.name)
    }

    @Test
    fun followerEmotesOnlyComeAlongForSomebodyWhoFollows() = runTest {
        twitch.follower = listOf("channelSmile")
        twitch.follows = false
        emotes.loadChannel(channel, userId = "me")
        assertNull(emotes.lookupOwnTwitch(channel, "channelSmile"))

        twitch.follows = true
        emotes.loadChannel(channel, userId = "me")
        assertEquals(EmoteProvider.Twitch, emotes.lookupOwnTwitch(channel, "channelSmile")?.provider)
    }

    @Test
    fun twitchEmotesKnowTheirChannelAndItsName() = runTest {
        twitch.own = listOf("Kappa")
        twitch.subs = mapOf("1" to listOf("forsenE"))
        twitch.users = mapOf("1" to "forsen")
        emotes.loadTwitchUserEmotes("me")

        val available = emotes.available(null).associateBy { it.name }
        assertEquals("1", available["forsenE"]?.ownerId)
        assertNull("Twitch's own have no channel", available["Kappa"]?.ownerId)
        assertEquals(EmoteOwner("1", "forsen", "https://example.com/1.png", subscribed = true), emotes.twitchOwners["1"])
    }

    @Test
    fun onlySubEmotesMakeAChannelASubscription() = runTest {
        twitch.subs = mapOf("1" to listOf("leshHi"))
        twitch.followed = mapOf("2" to listOf("forsenE"))
        twitch.users = mapOf("1" to "Lesh", "2" to "forsen")
        emotes.loadTwitchUserEmotes("me")

        assertTrue(emotes.twitchOwners.getValue("1").subscribed)
        assertFalse(emotes.twitchOwners.getValue("2").subscribed)
        assertEquals("a follower emote still belongs to its channel", "2", emotes.available(null).single { it.name == "forsenE" }.ownerId)
    }

    @Test
    fun bitsEmotesBelongToTheirChannelWithoutMakingItASubscription() = runTest {
        twitch.subs = mapOf("1" to listOf("leshHi"))
        twitch.bits = mapOf("1" to listOf("leshBits"), "3" to listOf("HyperCrown"))
        twitch.users = mapOf("1" to "Lesh", "3" to "HyperScapeEmotes")
        emotes.loadTwitchUserEmotes("me")

        assertEquals("1", emotes.available(null).single { it.name == "leshBits" }.ownerId)
        assertEquals("3", emotes.available(null).single { it.name == "HyperCrown" }.ownerId)
        assertFalse(emotes.twitchOwners.getValue("3").subscribed)
    }

    @Test
    fun aChannelNameIsAskedForOnlyOnce() = runTest {
        twitch.subs = mapOf("1" to listOf("forsenE"))
        twitch.users = mapOf("1" to "forsen")
        emotes.loadTwitchUserEmotes("me")
        emotes.loadTwitchUserEmotes("me")
        assertEquals(listOf(listOf("1")), twitch.usersAsked)
    }

    @Test
    fun followerEmotesBelongToTheirChannel() = runTest {
        twitch.follower = listOf("channelSmile")
        twitch.users = mapOf(channel to "xQc")
        emotes.loadChannel(channel, userId = "me")
        assertEquals(channel, emotes.lookupOwnTwitch(channel, "channelSmile")?.ownerId)
        emotes.loadFollowerEmoteOwner(channel)
        assertEquals("xQc", emotes.twitchOwners[channel]?.name)
    }

    @Test
    fun theOwnerIsAskedForOnlyWhereThereAreFollowerEmotes() = runTest {
        emotes.loadChannel(channel, userId = "me")
        emotes.loadFollowerEmoteOwner(channel)
        twitch.follower = listOf("channelSmile")
        emotes.loadChannel(channel, userId = "me")
        emotes.removeChannel(channel)
        emotes.loadFollowerEmoteOwner(channel)
        assertEquals(emptyList<List<String>>(), twitch.usersAsked)
    }

    @Test
    fun aReloadFindsTheOwnerToo() = runTest {
        emotes.loadChannel(channel, userId = "me")
        twitch.follower = listOf("channelSmile")
        twitch.users = mapOf(channel to "xQc")
        emotes.reload(listOf(channel), userId = "me")
        assertEquals("xQc", emotes.twitchOwners[channel]?.name)
    }

    // ---- reloading by hand ---------------------------------------------------------------------

    @Test
    fun aReloadAsksEveryProviderAgainAndTakesWhatChanged() = runTest {
        emotes.loadGlobal()
        emotes.loadChannel(channel, userId = null)
        val afterFirst = providers.calls

        providers.sevenTv = listOf("catJAM")
        assertEquals(emptySet<EmoteProvider>(), emotes.reload(listOf(channel), userId = null))
        assertEquals("three global lists and three channel lists", afterFirst + 6, providers.calls)
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "catJAM")?.provider)
    }

    @Test
    fun aReloadSaysWhichProviderDidNotAnswer() = runTest {
        providers.bttv = listOf("susge")
        emotes.loadChannel(channel, userId = null)

        providers.bttv = null
        assertEquals(setOf(EmoteProvider.Bttv), emotes.reload(listOf(channel), userId = null))
        assertEquals("what was there stays", EmoteProvider.Bttv, emotes.lookup(channel, "susge")?.provider)
    }

    @Test
    fun aReloadAsksNoProviderThatIsSwitchedOff() = runTest {
        switchedOn = setOf(EmoteProvider.Twitch, EmoteProvider.SevenTv)
        emotes.reload(listOf(channel), userId = null)
        assertEquals(2, providers.calls)
    }

    @Test
    fun aReloadBringsTheTwitchEmotesOfTheAccount() = runTest {
        twitch.own = listOf("Kappa")
        emotes.reload(emptyList(), userId = "me")
        assertEquals(EmoteProvider.Twitch, emotes.lookupOwnTwitch(null, "Kappa")?.provider)
    }

    @Test
    fun aReloadSaysWhenTwitchDidNotAnswer() = runTest {
        twitch.userEmotesFail = true
        assertEquals(setOf(EmoteProvider.Twitch), emotes.reload(emptyList(), userId = "me"))
    }

    // ---- providers the user switched off ------------------------------------------------------

    @Test
    fun aProviderSwitchedOffDoesNotHideAnothersEmoteOfThatName() = runTest {
        providers.ffz = listOf("susge")
        providers.sevenTv = listOf("susge")
        emotes.loadChannel(channel, userId = null)
        assertEquals(EmoteProvider.Ffz, emotes.lookup(channel, "susge")?.provider)

        switchedOn = switchedOn - EmoteProvider.Ffz
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "susge")?.provider)
        assertEquals(listOf(EmoteProvider.SevenTv), emotes.available(channel).map { it.provider })
    }

    @Test
    fun aProviderThatIsSwitchedOffIsNeverAsked() = runTest {
        switchedOn = setOf(EmoteProvider.Twitch, EmoteProvider.SevenTv)
        emotes.loadGlobal()
        emotes.loadChannel(channel, userId = null)
        assertEquals("7TV's global and channel list only", 2, providers.calls)
        assertFalse("no provider is owed", emotes.waitingForProvider.value)
    }

    @Test
    fun noEmotesAtAllAskNobody() = runTest {
        switchedOn = emptySet()
        emotes.loadGlobal()
        emotes.loadChannel(channel, userId = null)
        assertEquals(0, providers.calls)
        assertTrue(emotes.sevenTvSubscriptions().isEmpty())
    }

    @Test
    fun aProviderThatIsDownIsNoLongerWaitedForOnceSwitchedOff() = runTest {
        providers.ffz = null
        emotes.loadChannel(channel, userId = null)
        assertTrue(emotes.waitingForProvider.value)
        val afterFirst = providers.calls

        switchedOn = switchedOn - EmoteProvider.Ffz
        assertFalse(emotes.retryMissing())
        assertFalse(emotes.waitingForProvider.value)
        assertEquals(afterFirst, providers.calls)
    }

    @Test
    fun aProviderSwitchedOnLaterIsLoadedThen() = runTest {
        providers.bttv = listOf("catJAM")
        switchedOn = setOf(EmoteProvider.Twitch, EmoteProvider.SevenTv)
        emotes.loadChannel(channel, userId = null)
        assertNull(emotes.lookup(channel, "catJAM"))

        switchedOn = switchedOn + EmoteProvider.Bttv
        assertTrue(emotes.retryMissing())
        assertEquals(EmoteProvider.Bttv, emotes.lookup(channel, "catJAM")?.provider)
    }

    @Test
    fun sevenTvSwitchedOffSubscribesToNothing() = runTest {
        emotes.loadChannel(channel, userId = null)
        assertFalse(emotes.sevenTvSubscriptions().isEmpty())

        switchedOn = switchedOn - EmoteProvider.SevenTv
        assertTrue(emotes.sevenTvSubscriptions().isEmpty())
    }

    // ---- what the 7TV EventAPI pushes ----------------------------------------------------------

    @Test
    fun aPushedSevenTvEmoteDoesNotTakeANameBttvOwns() = runTest {
        providers.bttv = listOf("susge")
        providers.sevenTv = emptyList()
        emotes.loadChannel(channel, userId = null)

        emotes.applySevenTvUpdate(
            channel,
            SevenTvEvent.EmoteSetUpdate(
                setId = "set-$channel",
                actor = "someone",
                added = listOf(sevenTvEmote("susge"), sevenTvEmote("peepoHappy")),
                removed = emptyList(),
                renamed = emptyList(),
            ),
        )

        assertEquals(EmoteProvider.Bttv, emotes.lookup(channel, "susge")?.provider)
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "peepoHappy")?.provider)
    }

    @Test
    fun anOlderLoadDoesNotBringBackASetSwitchedAwayFrom() = runTest {
        providers.sevenTv = listOf("old")
        providers.bttvGate = CompletableDeferred()
        val full = launch { emotes.loadChannel(channel, userId = null) }
        runCurrent()

        providers.sharedSevenTvSet = true
        providers.sevenTv = listOf("new")
        emotes.refreshSevenTv(channel)
        providers.bttv = listOf("susge")
        providers.bttvGate!!.complete(Unit)
        full.join()

        assertNull(emotes.lookup(channel, "old"))
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "new")?.provider)
        assertEquals("the older load's BTTV answer still counts", EmoteProvider.Bttv, emotes.lookup(channel, "susge")?.provider)
        assertTrue(SevenTvSubscription.ofObject("emote_set.update", "shared-set") in emotes.sevenTvSubscriptions())
        assertFalse("no provider is owed", emotes.waitingForProvider.value)
    }

    @Test
    fun aPushForASetSwitchedAwayFromIsIgnored() = runTest {
        emotes.loadChannel(channel, userId = null)

        val added = emotes.applySevenTvUpdate(
            channel,
            SevenTvEvent.EmoteSetUpdate(
                setId = "set-before",
                actor = "someone",
                added = listOf(sevenTvEmote("peepoHappy")),
                removed = emptyList(),
                renamed = emptyList(),
            ),
        ).added

        assertTrue(added.isEmpty())
        assertNull(emotes.lookup(channel, "peepoHappy"))
    }

    @Test
    fun aPushWhileSevenTvIsAskedIsKeptOverItsOlderAnswer() = runTest {
        providers.sevenTv = listOf("catJAM")
        emotes.loadChannel(channel, userId = null)
        providers.sevenTvGate = CompletableDeferred()
        val refresh = launch { emotes.refreshSevenTv(channel) }
        runCurrent()

        val push = pushTo("set-$channel", added = listOf("peepoHappy"), removed = listOf("catJAM"))
        emotes.noteSevenTvPush(push)
        emotes.applySevenTvUpdate(channel, push)
        providers.sevenTvGate!!.complete(Unit)
        refresh.join()

        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "peepoHappy")?.provider)
        assertNull(emotes.lookup(channel, "catJAM"))
    }

    @Test
    fun aPushForTheSetSwitchedAwayFromIsNotAppliedToTheNewOne() = runTest {
        emotes.loadChannel(channel, userId = null)
        providers.sharedSevenTvSet = true
        providers.sevenTv = listOf("catJAM")
        providers.sevenTvGate = CompletableDeferred()
        val refresh = launch { emotes.refreshSevenTv(channel) }
        runCurrent()

        val push = pushTo("set-$channel", added = listOf("peepoHappy"))
        emotes.noteSevenTvPush(push)
        emotes.applySevenTvUpdate(channel, push)
        providers.sevenTvGate!!.complete(Unit)
        refresh.join()

        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "catJAM")?.provider)
        assertNull(emotes.lookup(channel, "peepoHappy"))
    }

    @Test
    fun aRenameAppliedAgainDoesNotTakeTheEmoteNowUnderTheOldName() = runTest {
        providers.sevenTv = listOf("A@x")
        emotes.loadChannel(channel, userId = null)
        // 7TV's answer already has both changes below.
        providers.sevenTv = listOf("B@x", "A@y")
        providers.sevenTvGate = CompletableDeferred()
        val refresh = launch { emotes.refreshSevenTv(channel) }
        runCurrent()

        // A rename without the picture, as the EventAPI may send it.
        val rename = pushTo("set-$channel").copy(renamed = listOf(sevenTvEmote("A").copy(id = "stv-x") to SevenTvActiveEmote(id = "stv-x", name = "B")))
        val add = pushTo("set-$channel").copy(added = listOf(sevenTvEmote("A").copy(id = "stv-y")))
        listOf(rename, add).forEach {
            emotes.noteSevenTvPush(it)
            emotes.applySevenTvUpdate(channel, it)
        }
        providers.sevenTvGate!!.complete(Unit)
        refresh.join()

        assertEquals("stv-x", emotes.lookup(channel, "B")?.id)
        assertEquals("stv-y", emotes.lookup(channel, "A")?.id)
    }

    @Test
    fun aRenameAppliedAgainFindsItsEmoteAfterAnotherTookTheNameForAWhile() = runTest {
        providers.sevenTv = listOf("B@y")
        emotes.loadChannel(channel, userId = null)
        // 7TV's answer already has the changes below: x came and went, y moved to A.
        providers.sevenTv = listOf("A@y")
        providers.sevenTvGate = CompletableDeferred()
        val refresh = launch { emotes.refreshSevenTv(channel) }
        runCurrent()

        val x = sevenTvEmote("A").copy(id = "stv-x")
        listOf(
            pushTo("set-$channel").copy(added = listOf(x)),
            pushTo("set-$channel").copy(removed = listOf(x)),
            pushTo("set-$channel").copy(renamed = listOf(sevenTvEmote("B").copy(id = "stv-y") to SevenTvActiveEmote(id = "stv-y", name = "A"))),
        ).forEach {
            emotes.noteSevenTvPush(it)
            emotes.applySevenTvUpdate(channel, it)
        }
        providers.sevenTvGate!!.complete(Unit)
        refresh.join()

        assertEquals("stv-y", emotes.lookup(channel, "A")?.id)
        assertNull(emotes.lookup(channel, "B"))
    }

    @Test
    fun aRenameAppliedAgainKeepsWhatTheNewerAnswerSaysAboutTheEmote() = runTest {
        providers.sevenTv = listOf("A@x~", "Z@x")
        emotes.loadChannel(channel, userId = null)
        providers.sevenTv = listOf("B@x~", "Z@x")
        providers.sevenTvGate = CompletableDeferred()
        val refresh = launch { emotes.refreshSevenTv(channel) }
        runCurrent()

        val rename = pushTo("set-$channel").copy(renamed = listOf(sevenTvEmote("A").copy(id = "stv-x") to SevenTvActiveEmote(id = "stv-x", name = "B")))
        emotes.noteSevenTvPush(rename)
        emotes.applySevenTvUpdate(channel, rename)
        providers.sevenTvGate!!.complete(Unit)
        refresh.join()

        assertEquals(true, emotes.lookup(channel, "B")?.zeroWidth)
        assertEquals(false, emotes.lookup(channel, "Z")?.zeroWidth)
    }

    @Test
    fun aRenameWithoutPictureThatFindsNothingAsksForTheSetAgain() = runTest {
        // As after a replay that left A empty: y is under neither name.
        providers.sevenTv = emptyList()
        emotes.loadChannel(channel, userId = null)

        val rename = pushTo("set-$channel").copy(renamed = listOf(sevenTvEmote("B").copy(id = "stv-y") to SevenTvActiveEmote(id = "stv-y", name = "A")))

        assertTrue(emotes.applySevenTvUpdate(channel, rename).needsReload)
        assertNull(emotes.lookup(channel, "A"))
    }

    @Test
    fun aPushForTheSetBeingSwitchedToIsKeptWhenAnotherChannelHasIt() = runTest {
        val other = "71092938"
        providers.sharedSevenTvSet = true
        emotes.loadChannel(other, userId = null)
        providers.sharedSevenTvSet = false
        emotes.loadChannel(channel, userId = null)
        providers.sharedSevenTvSet = true
        providers.sevenTv = listOf("catJAM")
        providers.sevenTvGate = CompletableDeferred()
        val refresh = launch { emotes.refreshSevenTv(channel) }
        runCurrent()

        // As SevenTvLiveUpdates routes it: kept for the loads, then given to the channels on that set.
        val push = pushTo("shared-set", added = listOf("peepoHappy"))
        emotes.noteSevenTvPush(push)
        emotes.channelsForSevenTvSet("shared-set").forEach { emotes.applySevenTvUpdate(it, push) }
        providers.sevenTvGate!!.complete(Unit)
        refresh.join()

        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "peepoHappy")?.provider)
        assertEquals(EmoteProvider.SevenTv, emotes.lookup(channel, "catJAM")?.provider)
    }

    private fun pushTo(setId: String, added: List<String> = emptyList(), removed: List<String> = emptyList()) =
        SevenTvEvent.EmoteSetUpdate(
            setId = setId,
            actor = "someone",
            added = added.map { sevenTvEmote(it) },
            removed = removed.map { sevenTvEmote(it) },
            renamed = emptyList(),
        )

    @Test
    fun aSevenTvChangeWhileAnotherProviderIsAskedAgainIsKept() = runTest {
        providers.sevenTv = listOf("catJAM")
        emotes.loadChannel(channel, userId = null)

        // BTTV is asked again and is slow to answer.
        providers.bttv = listOf("susge")
        providers.bttvGate = CompletableDeferred()
        val retry = launch { emotes.loadChannel(channel, userId = null, wanted = setOf(EmoteProvider.Bttv)) }
        runCurrent()

        emotes.applySevenTvUpdate(
            channel,
            SevenTvEvent.EmoteSetUpdate(
                setId = "set-$channel",
                actor = "someone",
                added = listOf(sevenTvEmote("peepoHappy")),
                removed = emptyList(),
                renamed = emptyList(),
            ),
        )
        providers.bttvGate!!.complete(Unit)
        retry.join()

        assertEquals("pushed while BTTV was being asked", EmoteProvider.SevenTv, emotes.lookup(channel, "peepoHappy")?.provider)
        assertEquals(EmoteProvider.Bttv, emotes.lookup(channel, "susge")?.provider)
    }

    @Test
    fun theChannelIsSubscribedToWithTheSetAndTheUserItReported() = runTest {
        emotes.loadChannel(channel, userId = null)
        assertEquals(
            setOf(
                SevenTvSubscription.ofObject("emote_set.update", "set-$channel"),
                SevenTvSubscription.ofObject("user.update", "user-$channel"),
            ),
            emotes.sevenTvSubscriptions(),
        )
        assertEquals(listOf(channel), emotes.channelsForSevenTvSet("set-$channel"))
        assertEquals(listOf(channel), emotes.channelsForSevenTvUser("user-$channel"))
    }

    @Test
    fun removingAChannelDropsItsEmotesAndFollowerEmotesButKeepsGlobalAndOtherChannels() = runTest {
        providers.ffz = listOf("global")
        emotes.loadGlobal()
        providers.ffz = listOf("channel")
        twitch.follower = listOf("follower")
        emotes.loadChannel(channel, userId = channel)
        emotes.loadChannel("other", userId = null)
        assertTrue(emotes.lookupOwnTwitch(channel, "follower") != null)
        emotes.removeChannel(channel)
        assertNull(emotes.lookup(channel, "channel"))
        assertNull(emotes.lookupOwnTwitch(channel, "follower"))
        assertTrue(emotes.lookup(channel, "global") != null)
        assertTrue(emotes.lookup("other", "channel") != null)
        assertTrue(emotes.channelsForSevenTvSet("set-$channel").isEmpty())
        assertTrue(emotes.channelsForSevenTvUser("user-$channel").isEmpty())
        emotes.loadChannel(channel, userId = null)
        assertTrue(emotes.lookup(channel, "channel") != null)
    }

    @Test
    fun removingOneChannelKeepsTheSevenTvSetAnotherChannelShares() = runTest {
        providers.sharedSevenTvSet = true
        emotes.loadChannel(channel, userId = null)
        emotes.loadChannel("other", userId = null)
        assertEquals(setOf(channel, "other"), emotes.channelsForSevenTvSet("shared-set").toSet())
        emotes.removeChannel(channel)
        assertEquals(listOf("other"), emotes.channelsForSevenTvSet("shared-set"))
        assertEquals(
            setOf(
                SevenTvSubscription.ofObject("emote_set.update", "shared-set"),
                SevenTvSubscription.ofObject("user.update", "user-other"),
            ),
            emotes.sevenTvSubscriptions(),
        )
    }

    @Test
    fun anInFlightLoadCannotRestoreARemovedChannelOrOverwriteItsRejoin() = runTest {
        providers.ffz = listOf("old")
        val gate = CompletableDeferred<Unit>()
        providers.bttvGate = gate
        val pending = launch { emotes.loadChannel(channel, userId = null) }
        runCurrent()
        emotes.removeChannel(channel)
        providers.bttvGate = null
        providers.ffz = listOf("new")
        emotes.loadChannel(channel, userId = null)
        gate.complete(Unit)
        pending.join()
        assertNull(emotes.lookup(channel, "old"))
        assertTrue(emotes.lookup(channel, "new") != null)
        emotes.removeChannel(channel)
        val calls = providers.calls
        emotes.refreshChannel(channel)
        emotes.refreshSevenTv(channel)
        emotes.retryMissing()
        assertEquals(calls, providers.calls)
        assertTrue(emotes.sevenTvSubscriptions().isEmpty())
    }

    @Test
    fun aCancelledLoadKeepsTheEmotesAndSevenTvSetItHad() = runTest {
        providers.sevenTv = listOf("old")
        emotes.loadChannel(channel, userId = null)
        providers.sharedSevenTvSet = true
        providers.sevenTv = listOf("new")
        providers.bttvGate = CompletableDeferred()

        val pending = launch { emotes.loadChannel(channel, userId = null) }
        runCurrent()
        pending.cancel()
        pending.join()

        assertTrue(emotes.lookup(channel, "old") != null)
        assertNull(emotes.lookup(channel, "new"))
        assertTrue(SevenTvSubscription.ofObject("emote_set.update", "set-$channel") in emotes.sevenTvSubscriptions())
    }

    @Test
    fun removingWhileProvidersAreLoadingLeavesNoEmotesOrSubscriptions() = runTest {
        val gate = CompletableDeferred<Unit>()
        providers.bttvGate = gate
        val pending = launch { emotes.loadChannel(channel, userId = null) }
        runCurrent()
        emotes.removeChannel(channel)
        gate.complete(Unit)
        pending.join()
        assertEquals(0, emotes.loadedCount())
        assertTrue(emotes.sevenTvSubscriptions().isEmpty())
        assertTrue(emotes.arrived.value.isEmpty())
    }

    private fun sevenTvEmote(name: String) = SevenTvActiveEmote(
        id = "stv-$name",
        name = name,
        data = SevenTvEmoteData(host = SevenTvHost("//cdn.7tv.app/emote/stv-$name")),
    )

    // ---- the account's Twitch emotes of the last start ------------------------------------------

    private val twitchFiles by lazy { TwitchEmoteFiles(folder.root.resolve("twitch-emotes")) }

    private fun nextStart() = EmoteRepository(twitch, providers, trouble, twitchFiles = twitchFiles) { clock }

    private fun EmoteRepository.twitchNames() = available(null).filter { it.provider == EmoteProvider.Twitch }.map { it.name }.toSet()

    @Test
    fun theNextStartHasTheAccountsEmotesWithoutAskingTwitch() = runTest {
        twitch.own = listOf("Kappa")
        twitch.subs = mapOf("1" to listOf("forsenE"))
        twitch.users = mapOf("1" to "forsen")
        nextStart().loadTwitchUserEmotes("1001")
        val asked = twitch.userEmoteCalls to twitch.usersAsked.size

        clock += 60 * 60_000L
        val later = nextStart()
        later.loadTwitchUserEmotes("1001")

        assertEquals("neither the emotes nor their channels are asked for", asked, twitch.userEmoteCalls to twitch.usersAsked.size)
        assertEquals(setOf("Kappa", "forsenE"), later.twitchNames())
        assertEquals("1", later.lookupOwnTwitch(null, "forsenE")?.ownerId)
        assertEquals(EmoteOwner("1", "forsen", "https://example.com/1.png", subscribed = true), later.twitchOwners["1"])
    }

    @Test
    fun oldEmotesShowAtOnceAndAreAskedForOnceTheChannelsHadTheirTurn() = runTest {
        twitch.own = listOf("Kappa")
        nextStart().loadTwitchUserEmotes("1001")
        clock += 7 * 60 * 60_000L
        twitch.own = listOf("Kappa", "NewSub")
        val later = nextStart()

        val load = launch { later.loadTwitchUserEmotes("1001") }
        runCurrent()
        assertEquals(setOf("Kappa"), later.twitchNames())
        assertEquals("not right at the start", 1, twitch.userEmoteCalls)

        load.join()
        assertEquals(2, twitch.userEmoteCalls)
        assertEquals(setOf("Kappa", "NewSub"), later.twitchNames())
        assertEquals("and kept for the start after", setOf("Kappa", "NewSub"), twitchFiles.read("1001")!!.emotes.map { it.name }.toSet())
    }

    @Test
    fun aReloadByHandAlwaysAsksTwitch() = runTest {
        twitch.own = listOf("Kappa")
        nextStart().loadTwitchUserEmotes("1001")
        twitch.own = listOf("Kappa", "NewSub")
        val later = nextStart()
        later.loadTwitchUserEmotes("1001")

        later.reload(emptyList(), userId = "1001")
        assertEquals(2, twitch.userEmoteCalls)
        assertEquals(setOf("Kappa", "NewSub"), later.twitchNames())
    }

    @Test
    fun accountsNeverSeeEachOthersEmotes() = runTest {
        twitch.own = listOf("FirstAccountsEmote")
        nextStart().loadTwitchUserEmotes("1001")
        twitch.own = listOf("SecondAccountsEmote")
        nextStart().loadTwitchUserEmotes("1002")

        val later = nextStart()
        later.loadTwitchUserEmotes("1002")
        assertEquals(setOf("SecondAccountsEmote"), later.twitchNames())
        later.loadTwitchUserEmotes("1001")
        assertEquals(setOf("FirstAccountsEmote"), later.twitchNames())
        assertEquals("both came from the phone", 2, twitch.userEmoteCalls)
    }

    @Test
    fun anAccountTakenOffThePhoneTakesItsEmotesAlong() = runTest {
        twitch.own = listOf("Kappa")
        nextStart().loadTwitchUserEmotes("1001")
        nextStart().loadTwitchUserEmotes("1002")

        nextStart().forgetTwitchUserEmotes(setOf("1001"))
        assertNull(twitchFiles.read("1001"))
        assertTrue("the other account keeps its own", twitchFiles.read("1002") != null)

        nextStart().forgetTwitchUserEmotes(userIds = null)
        assertNull(twitchFiles.read("1002"))
        assertEquals(0L, twitchFiles.size())
    }

    @Test
    fun aLoadOnItsWayWhenTheAccountGoesKeepsNothing() = runTest {
        twitch.own = listOf("Kappa")
        twitch.userEmotesGate = CompletableDeferred()
        val running = nextStart()
        val load = launch { running.loadTwitchUserEmotes("1001") }
        runCurrent()

        running.clear()
        running.forgetTwitchUserEmotes(userIds = null)
        twitch.userEmotesGate!!.complete(Unit)
        load.join()

        assertTrue(running.twitchNames().isEmpty())
        assertNull(twitchFiles.read("1001"))
    }

    /** The other account is already loading its own when the first one's data goes. */
    @Test
    fun anAccountTakenOffThePhoneLeavesTheLoadOfTheOtherAlone() = runTest {
        twitch.own = listOf("Kappa")
        twitch.userEmotesGate = CompletableDeferred()
        val running = nextStart()
        val load = launch { running.loadTwitchUserEmotes("1002") }
        runCurrent()

        running.forgetTwitchUserEmotes(setOf("1001"))
        twitch.userEmotesGate!!.complete(Unit)
        load.join()

        assertEquals(setOf("Kappa"), running.twitchNames())
        assertTrue(twitchFiles.read("1002") != null)
    }

    // ---- from one account to the next -------------------------------------------------------

    @Test
    fun theNextAccountHasNoneOfThePreviousOnesEmotes() = runTest {
        twitch.own = listOf("Kappa")
        twitch.subs = mapOf("1" to listOf("forsenE"))
        twitch.follower = listOf("channelSmile")
        providers.bttv = listOf("catJAM")
        emotes.loadTwitchUserEmotes("1001")
        emotes.loadChannel(channel, userId = "1001")
        assertTrue(emotes.lookupOwnTwitch(channel, "channelSmile") != null)

        emotes.clearAccountEmotes()
        assertNull(emotes.lookupOwnTwitch(channel, "forsenE"))
        assertNull(emotes.lookupOwnTwitch(channel, "channelSmile"))
        assertEquals("the channel's own stay", EmoteProvider.Bttv, emotes.lookup(channel, "catJAM")?.provider)

        emotes.loadFollowerEmotes(channel, userId = "1002", emotes.accountChanges)
        assertTrue("the next one follows too", emotes.lookupOwnTwitch(channel, "channelSmile") != null)
        twitch.follows = false
        emotes.loadFollowerEmotes(channel, userId = "1002", emotes.accountChanges)
        assertNull("and no longer does", emotes.lookupOwnTwitch(channel, "channelSmile"))
    }

    @Test
    fun followerEmotesOnTheirWayForThePreviousAccountAreDropped() = runTest {
        emotes.loadChannel(channel, userId = null)
        twitch.follower = listOf("channelSmile")
        twitch.channelEmotesGate = CompletableDeferred()
        val load = launch { emotes.loadFollowerEmotes(channel, userId = "1001", emotes.accountChanges) }
        runCurrent()

        emotes.clearAccountEmotes()
        twitch.channelEmotesGate!!.complete(Unit)
        load.join()
        assertNull(emotes.lookupOwnTwitch(channel, "channelSmile"))
    }

    @Test
    fun followerEmotesOfAnAccountLeftBeforeTheirTurnAreNotAskedFor() = runTest {
        emotes.loadChannel(channel, userId = null)
        twitch.follower = listOf("channelSmile")
        val account = emotes.accountChanges
        emotes.clearAccountEmotes()
        emotes.loadFollowerEmotes(channel, userId = "1001", account)
        assertEquals(0, twitch.followerAsked)
        assertNull(emotes.lookupOwnTwitch(channel, "channelSmile"))
    }

    /** Each new version has the 7TV subscriptions and the emote picker look at every channel again. */
    @Test
    fun onlyChangedFollowerEmotesMakeANewVersion() = runTest {
        suspend fun changes(): Boolean {
            val before = emotes.version.value
            emotes.loadFollowerEmotes(channel, userId = "1001", emotes.accountChanges)
            return emotes.version.value != before
        }
        twitch.users = mapOf(channel to "forsen")
        emotes.loadChannel(channel, userId = "1001")
        assertFalse("none before and after", changes())
        twitch.follower = listOf("channelSmile")
        assertTrue(changes())
        assertFalse("the same ones", changes())
        twitch.follows = false
        assertTrue("gone", changes())
    }

    @Test
    fun followerEmotesStayWhenTwitchDoesNotAnswer() = runTest {
        twitch.follower = listOf("channelSmile")
        emotes.loadChannel(channel, userId = "1001")
        twitch.followsFails = IOException("Twitch is down")
        emotes.loadFollowerEmotes(channel, userId = "1001", emotes.accountChanges)
        assertTrue(emotes.lookupOwnTwitch(channel, "channelSmile") != null)
    }

    /** What shows emotes or subscribes to them looks again only when the version moves. */
    @Test
    fun clearingTellsEveryoneWhoShowsEmotes() = runTest {
        providers.sevenTv = listOf("peepoHappy")
        emotes.loadChannel(channel, userId = null)
        val before = emotes.version.value
        emotes.clear()
        assertTrue(emotes.version.value > before)
        assertTrue(emotes.sevenTvSubscriptions().isEmpty())
    }
}
