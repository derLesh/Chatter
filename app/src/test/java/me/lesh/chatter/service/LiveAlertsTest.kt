package me.lesh.chatter.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.LiveAlertChoices
import me.lesh.chatter.net.HelixStream
import me.lesh.chatter.net.LiveStreamsApi
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LiveAlertsTest {
    @Test
    fun channelsInTheListNotifyUntilTurnedOff() {
        val choices = LiveAlertChoices()
        assertTrue(choices.wanted("forsen", inList = true))
        val off = choices.with("forsen", inList = true, enabled = false)
        assertFalse(off.wanted("forsen", inList = true))
        assertTrue(off.with("forsen", inList = true, enabled = true).wanted("forsen", inList = true))
    }

    @Test
    fun otherFollowsOnlyNotifyWhenTurnedOn() {
        val choices = LiveAlertChoices()
        assertFalse(choices.wanted("xqc", inList = false))
        val on = choices.with("xqc", inList = false, enabled = true)
        assertTrue(on.wanted("xqc", inList = false))
        assertEquals(LiveAlertChoices(), on.with("xqc", inList = false, enabled = false))
    }

    @Test
    fun onlyTheStepFromOfflineToLiveCounts() {
        assertEquals(setOf("b"), LiveAlerts.wentLive(before = setOf("a"), now = setOf("a", "b")))
        assertEquals(emptySet<String>(), LiveAlerts.wentLive(before = setOf("a", "b"), now = setOf("a")))
    }

    @Test
    fun followedStreamsAreOnlyAskedForAChannelOutsideTheListThatWasTurnedOn() {
        val list = listOf("forsen")
        assertFalse("nothing turned on by default", LiveAlerts.followedWanted(LiveAlertChoices(), list))
        val on = LiveAlertChoices().with("xqc", inList = false, enabled = true)
        assertTrue(LiveAlerts.followedWanted(on, list))
        assertFalse("added to the list since, it is asked for there", LiveAlerts.followedWanted(on, list + "xqc"))
    }

    @Test
    fun theListIsOnlyAskedForInTheBackgroundWhileOneOfItsChannelsNotifies() {
        val list = listOf("forsen", "xqc")
        assertTrue(LiveAlerts.anyWanted(LiveAlertChoices(), list))
        val oneOff = LiveAlertChoices().with("forsen", inList = true, enabled = false)
        assertTrue(LiveAlerts.anyWanted(oneOff, list))
        assertFalse(LiveAlerts.anyWanted(oneOff.with("xqc", inList = true, enabled = false), list))
    }

    @Test
    fun looksAtOnceAfterAStartAndThenOnlyWhenDue() {
        assertEquals("the phone started 5 s ago", 0L, LiveAlerts.untilNextLook(lastLook = null, interval = 120_000, now = 5_000))
        assertEquals(90_000L, LiveAlerts.untilNextLook(lastLook = 5_000, interval = 120_000, now = 35_000))
        assertEquals("long overdue", 0L, LiveAlerts.untilNextLook(lastLook = 5_000, interval = 120_000, now = 900_000))
    }

    // ---- from the start on ------------------------------------------------------------------

    private class FakeStreams : LiveStreamsApi {
        var liveFor: () -> Set<String> = { emptySet() }
        var live: Set<String>
            get() = liveFor()
            set(value) {
                liveFor = { value }
            }
        /** Each channel's current stream; ending it and going live again makes the next. */
        val ended = HashMap<String, Int>()
        val asked = mutableListOf<List<String>>()
        var beforeAnswer: suspend () -> Unit = {}

        override suspend fun liveStreams(logins: List<String>): List<HelixStream> {
            asked += logins
            beforeAnswer()
            return logins.filter { it in live }.map { stream(it) }
        }

        private fun stream(login: String) =
            HelixStream(id = "$login-${ended[login] ?: 0}", userId = "id-$login", userLogin = login)

        fun end(login: String) {
            live -= login
            followedLive -= login
            ended.merge(login, 1, Int::plus)
        }

        var followedLive = emptySet<String>()

        override suspend fun followedStreams(userId: String) = followedLive.map { stream(it) }
    }

    /** Answers with the channel list only once [read] is completed, as the real store after the start. */
    private class SlowStore(private val store: DataStore<Preferences>) : DataStore<Preferences> by store {
        val read = CompletableDeferred<Unit>()
        override val data = flow {
            read.await()
            emitAll(store.data)
        }
    }

    private val streams = FakeStreams()
    private val twitch = FakeTwitchLogin(scopes = setOf("user:read:follows"))
    private val visible = MutableStateFlow(true)
    private val notified = mutableListOf<String>()
    private var afterNotify: suspend () -> Unit = {}
    private var slept = 0L

    private lateinit var channels: ChannelRepository

    private fun TestScope.alerts(
        store: DataStore<Preferences> = MemoryStore(LIST),
        settingsStore: DataStore<Preferences> = MemoryStore(),
    ) = LiveAlerts(
        streams,
        twitch.auth,
        ChannelRepository(store, twitch.helix, backgroundScope).also { channels = it },
        SettingsRepository(settingsStore, backgroundScope).liveNotifications,
        visible,
        notify = {
            notified += it.userLogin
            afterNotify()
        },
        backgroundScope,
        clock = { testScheduler.currentTime + 5_000 + slept },
    )

    private fun TestScope.start(
        store: DataStore<Preferences> = MemoryStore(LIST),
        settingsStore: DataStore<Preferences> = MemoryStore(),
    ) = alerts(store, settingsStore).start()

    @Test
    fun whatIsLiveWhileTheListIsStillReadDidNotJustGoLive() = runTest {
        twitch.logIn("1")
        streams.live = setOf("forsen", "xqc")
        val store = SlowStore(MemoryStore(LIST))
        start(store)
        advanceTimeBy(1_000)
        assertEquals("nothing to ask about yet", emptyList<List<String>>(), streams.asked)

        store.read.complete(Unit)
        advanceTimeBy(10 * 60_000L)
        assertEquals(listOf("forsen", "xqc"), streams.asked.first())
        assertEquals(emptyList<String>(), notified)

        streams.end("forsen")
        advanceTimeBy(3 * 60_000L)
        streams.live = setOf("forsen", "xqc")
        advanceTimeBy(3 * 60_000L)
        assertEquals("the step to live is still told", listOf("forsen"), notified)
    }

    @Test
    fun looksRightAfterTheLoginInsteadOfTwoMinutesLater() = runTest {
        start()
        advanceTimeBy(1_000)
        assertEquals("nobody is logged in", emptyList<List<String>>(), streams.asked)

        var loggedInAt: Long? = null
        backgroundScope.launch {
            twitch.auth.state.first { it is AuthState.LoggedIn }
            loggedInAt = testScheduler.currentTime
        }
        var askedAt: Long? = null
        streams.liveFor = {
            if (askedAt == null) askedAt = testScheduler.currentTime
            emptySet()
        }
        twitch.logIn("1")
        runCurrent()
        assertNotNull(askedAt)
        assertEquals(loggedInAt, askedAt)
    }

    @Test
    fun nothingIsAskedInTheBackgroundOfSomebodyWhoTurnedLiveNotificationsOff() = runTest {
        twitch.logIn("1")
        visible.value = false
        val saved = MemoryStore()
        SettingsRepository(saved, backgroundScope).setLiveNotifications(false)
        val slow = SlowStore(saved)
        start(settingsStore = slow)
        advanceTimeBy(1_000)
        assertEquals("not known yet", emptyList<List<String>>(), streams.asked)

        slow.read.complete(Unit)
        advanceTimeBy(10 * 60_000L)
        assertEquals(emptyList<List<String>>(), streams.asked)

        visible.value = true
        runCurrent()
        assertEquals("the tabs still show who is live", 1, streams.asked.size)
    }

    @Test
    fun comingBackToTheAppDoesNotAskAgainBeforeItIsDue() = runTest {
        twitch.logIn("1")
        start()
        advanceTimeBy(30_000)
        visible.value = false
        advanceTimeBy(1_000)
        visible.value = true
        advanceTimeBy(1_000)
        assertEquals(1, streams.asked.size)
        advanceTimeBy(2 * 60_000L)
        assertEquals(2, streams.asked.size)
    }

    @Test
    fun anotherAccountIsNotToldAboutWhatWasLiveAlready() = runTest {
        twitch.logIn("2")
        twitch.logIn("1")
        start()
        advanceTimeBy(10_000)
        // The test's clock runs on while the switch writes to the store, so not set before it.
        streams.liveFor = { if (twitch.auth.account?.userId == "2") setOf("forsen") else emptySet() }
        twitch.auth.switchTo("2")
        advanceTimeBy(5 * 60_000L)
        assertEquals(emptyList<String>(), notified)
    }

    @Test
    fun aChannelAddedWhileItIsLiveDidNotJustGoLive() = runTest {
        twitch.logIn("1")
        streams.live = setOf("lirik")
        start()
        advanceTimeBy(10_000)
        channels.add("lirik")
        advanceTimeBy(5 * 60_000L)
        assertTrue("asked about by now", "lirik" in streams.asked.last())
        assertEquals(emptyList<String>(), notified)

        streams.end("lirik")
        advanceTimeBy(3 * 60_000L)
        streams.live = setOf("lirik")
        advanceTimeBy(3 * 60_000L)
        assertEquals("its next stream is told", listOf("lirik"), notified)
    }

    @Test
    fun aFollowedChannelTurnedOnWhileItIsLiveDidNotJustGoLive() = runTest {
        twitch.logIn("1")
        streams.followedLive = setOf("lirik")
        start()
        advanceTimeBy(10_000)
        channels.setLiveAlert("lirik", enabled = true)
        advanceTimeBy(5 * 60_000L)
        assertEquals(emptyList<String>(), notified)

        streams.end("lirik")
        advanceTimeBy(3 * 60_000L)
        streams.followedLive = setOf("lirik")
        advanceTimeBy(3 * 60_000L)
        assertEquals("its next stream is told", listOf("lirik"), notified)
    }

    @Test
    fun aStreamMissingFromOneLookIsNotToldAgain() = runTest {
        twitch.logIn("1")
        visible.value = false
        start()
        advanceTimeBy(4 * 60_000L)
        streams.live = setOf("forsen")
        advanceTimeBy(3 * 60_000L)
        assertEquals(listOf("forsen"), notified)

        streams.live = emptySet()
        advanceTimeBy(3 * 60_000L)
        streams.live = setOf("forsen")
        advanceTimeBy(3 * 60_000L)
        assertEquals("still the same stream", listOf("forsen"), notified)
    }

    @Test
    fun theNextStreamIsToldAfterANightWithoutANetwork() = runTest {
        twitch.logIn("1")
        visible.value = false
        streams.live = setOf("forsen", "xqc")
        start()
        advanceTimeBy(60 * 60_000L)

        withoutNetwork(8 * 60 * 60_000L) {
            streams.end("forsen")
            streams.live = setOf("forsen", "xqc")
        }
        advanceTimeBy(60 * 60_000L)
        assertEquals("xqc's stream ran through the night", listOf("forsen"), notified)
    }

    @Test
    fun aStreamThatRestartsBetweenTwoLooksIsNotToldAgain() = runTest {
        twitch.logIn("1")
        visible.value = false
        streams.live = setOf("forsen")
        start()
        advanceTimeBy(10 * 60_000L)
        streams.end("forsen")
        streams.live = setOf("forsen")
        advanceTimeBy(10 * 60_000L)
        assertEquals(emptyList<String>(), notified)

        withoutNetwork(4 * 60_000L) {
            streams.end("forsen")
            streams.live = setOf("forsen")
        }
        advanceTimeBy(10 * 60_000L)
        assertEquals("one missed look is no night", emptyList<String>(), notified)
    }

    private fun TestScope.withoutNetwork(ms: Long, meanwhile: () -> Unit) {
        streams.beforeAnswer = { throw IOException("no network") }
        advanceTimeBy(ms)
        meanwhile()
        streams.beforeAnswer = {}
    }

    @Test
    fun openingTheAppWhileItNotifiesTellsNoStreamTwice() = runTest {
        twitch.logIn("1")
        visible.value = false
        start()
        advanceTimeBy(10_000)
        streams.live = setOf("forsen", "xqc")
        afterNotify = {
            if (notified.size == 2) {
                visible.value = true
                awaitCancellation()
            }
        }
        advanceTimeBy(3 * 60_000L)
        afterNotify = {}
        advanceTimeBy(3 * 60_000L)
        assertEquals(1, notified.count { it == notified.first() })
        assertEquals(setOf("forsen", "xqc"), notified.toSet())
    }

    @Test
    fun aLookCalledOffIsMadeAgainAtOnce() = runTest {
        twitch.logIn("1")
        visible.value = false
        var answering = false
        streams.beforeAnswer = { if (!answering) awaitCancellation() }
        start()
        advanceTimeBy(1_000)
        assertEquals(1, streams.asked.size)
        answering = true
        visible.value = true
        advanceTimeBy(1_000)
        assertEquals(2, streams.asked.size)
    }

    /** While the phone sleeps the clock runs on, and waits in the app stand still. */
    @Test
    fun wokenAfterASleepItLooksAtOnceAndOnlyIfDue() = runTest {
        twitch.logIn("1")
        visible.value = false
        val alerts = alerts()
        alerts.start()
        advanceTimeBy(1_000)
        assertEquals(1, streams.asked.size)
        alerts.lookIfDue()
        assertEquals("not due yet", 1, streams.asked.size)

        slept = 3 * 60_000L
        streams.live = setOf("forsen")
        assertEquals(0L, alerts.untilNextBackgroundLook())
        alerts.lookIfDue()
        assertEquals(2, streams.asked.size)
        assertEquals("made by the time the phone may sleep again", listOf("forsen"), notified)

        advanceTimeBy(1_000)
        assertEquals("the next is due three minutes later", 2, streams.asked.size)
        assertEquals(179_000L, alerts.untilNextBackgroundLook())
    }

    /** The notification stays when Android ends the app, and a tap starts a new process. */
    @Test
    fun aNotificationFromBeforeARestartIsStillKnown() = runTest {
        val store = MemoryStore(LIST)
        ChannelRepository(store, twitch.helix, backgroundScope).setLiveAlert("lirik", enabled = true)
        val alerts = alerts(store)
        assertTrue(alerts.mayHaveNotified("lirik"))
        assertFalse(alerts.mayHaveNotified("somebody"))
    }

    private companion object {
        val LIST = preferencesOf(stringPreferencesKey("channels") to "forsen,xqc")
    }
}
