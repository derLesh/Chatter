package me.lesh.chatter.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.testing.SlowStore
import me.lesh.chatter.testing.pass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LiveAlertsTest {
    @get:Rule
    val main = MainDispatcher()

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

    // From the start on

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

    private val streams = FakeStreams()
    private val twitch = FakeTwitchLogin(scopes = setOf("user:read:follows"))
    private val visible = MutableStateFlow(true)
    private val notified = mutableListOf<String>()
    private var afterNotify: suspend () -> Unit = {}
    private val connected = MutableStateFlow(true)
    private val wakeUps = MutableSharedFlow<Unit>()

    /** How long the phone slept. The clock counts it, waits do not. */
    private var asleep = 0L

    /** The phone's own list, which outlives [LiveAlerts]. */
    private val phone = object : LiveNotifications {
        var shown = emptySet<String>()

        override suspend fun notifyLive(stream: HelixStream) {
            notified += stream.userLogin
            shown += stream.userLogin
            afterNotify()
        }

        override suspend fun shownLive() = shown

        override suspend fun clearLive(logins: Collection<String>) {
            shown -= logins.toSet()
        }
    }

    private lateinit var channels: ChannelRepository

    private fun TestScope.alerts(
        store: DataStore<Preferences> = MemoryStore(LIST),
        settingsStore: DataStore<Preferences> = MemoryStore(),
        login: FakeTwitchLogin = twitch,
    ) = LiveAlerts(
        streams,
        login.auth,
        ChannelRepository(store, login.helix, backgroundScope).also { channels = it },
        SettingsRepository(settingsStore, backgroundScope).liveNotifications,
        visible,
        phone,
        backgroundScope,
        connected,
        wakeUps,
        clock = { testScheduler.currentTime + 5_000 + asleep },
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
    fun theTabsShowWhoIsLiveSoonAfterABackgroundThatDidNotAskForTheList() = runTest {
        twitch.logIn("1")
        visible.value = false
        start()
        runCurrent()
        listOf("forsen", "xqc").forEach { channels.setLiveAlert(it, enabled = false) }
        advanceTimeBy(4 * 60_000L)
        streams.live = setOf("forsen")
        val before = streams.asked.size

        visible.value = true
        advanceTimeBy(10_000)
        assertEquals(before + 1, streams.asked.size)
        assertEquals(true, channels.info.value["forsen"]?.isLive)
        advanceTimeBy(60_000)
        assertEquals("known now", before + 1, streams.asked.size)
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

    /** Twitch tells a guest nothing, so the end of these streams would never be noticed. */
    @Test
    fun noChannelStaysLiveForAGuestAfterLoggingOut() = runTest {
        twitch.logIn("1")
        streams.live = setOf("forsen")
        start()
        advanceTimeBy(10_000)
        assertEquals(true, channels.info.value["forsen"]?.isLive)

        twitch.auth.logout()
        twitch.auth.continueAsGuest()
        advanceTimeBy(1_000)
        assertEquals(false, channels.info.value["forsen"]?.isLive)

        twitch.logIn("1")
        advanceTimeBy(1_000)
        assertEquals("logged in again", true, channels.info.value["forsen"]?.isLive)
        assertEquals("it did not just go live", emptyList<String>(), notified)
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

    @Test
    fun theTabsShowWhoIsLiveSoonAfterAStartWithoutANetwork() = runTest {
        twitch.logIn("1")
        streams.live = setOf("forsen")
        connected.value = false
        start()
        withoutNetwork(50_000) {
            assertEquals("not asked again while offline", 1, streams.asked.size)
        }
        connected.value = true
        advanceTimeBy(5_000)
        assertEquals(true, channels.info.value["forsen"]?.isLive)
        assertEquals(2, streams.asked.size)
        advanceTimeBy(60_000)
        assertEquals("answered, so not asked before it is due", 2, streams.asked.size)
        assertEquals("it was live already", emptyList<String>(), notified)
    }

    @Test
    fun whileTwitchFailsItIsAskedAgainWithGrowingWaits() = runTest {
        twitch.logIn("1")
        start()
        withoutNetwork(29_000) { assertEquals("after 0, 2, 6 and 14 s", 4, streams.asked.size) }
    }

    @Test
    fun aFailedLookIsNotMadeAgainEarlierInTheBackgroundButOnComingBack() = runTest {
        twitch.logIn("1")
        visible.value = false
        streams.live = setOf("forsen")
        start()
        withoutNetwork(100_000) { assertEquals(1, streams.asked.size) }
        visible.value = true
        advanceTimeBy(5_000)
        assertEquals(2, streams.asked.size)
        assertEquals(true, channels.info.value["forsen"]?.isLive)
    }

    /** An hour on the table: Twitch's PING wakes the phone every five minutes, for two seconds. */
    @Test
    fun aPhoneThatSleepsHearsOfAStreamWithTheNextPing() = runTest {
        twitch.logIn("1")
        visible.value = false
        start()
        pass(2_000)
        assertEquals(1, streams.asked.size)

        repeat(12) { ping ->
            asleep += 5 * 60_000L - 2_000
            if (ping == 5) streams.live = setOf("forsen")
            wakeUps.emit(Unit)
            runCurrent()
            assertEquals("one look per PING", ping + 2, streams.asked.size)
            assertEquals(if (ping < 5) emptyList() else listOf("forsen"), notified)
            pass(2_000)
        }
    }

    @Test
    fun aPingBeforeALookIsDueAsksNothing() = runTest {
        twitch.logIn("1")
        visible.value = false
        start()
        pass(2_000)
        repeat(10) {
            asleep += 10_000
            wakeUps.emit(Unit)
            pass(1_000)
        }
        assertEquals(1, streams.asked.size)
        asleep += 68_000 - 1
        wakeUps.emit(Unit)
        runCurrent()
        assertEquals("a millisecond early", 1, streams.asked.size)
        asleep += 1
        wakeUps.emit(Unit)
        runCurrent()
        assertEquals(2, streams.asked.size)
        pass(3 * 60_000L - 1)
        assertEquals(2, streams.asked.size)
        pass(1)
        assertEquals("awake, it needs no PING", 3, streams.asked.size)
    }

    @Test
    fun aPingAsksNothingWithLiveNotificationsOff() = runTest {
        twitch.logIn("1")
        visible.value = false
        val saved = MemoryStore()
        SettingsRepository(saved, backgroundScope).setLiveNotifications(false)
        start(settingsStore = saved)
        repeat(12) {
            asleep += 5 * 60_000L
            wakeUps.emit(Unit)
            pass(1_000)
        }
        assertEquals(emptyList<List<String>>(), streams.asked)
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

    /** In the background, with a notification for a stream of forsen's that just began. */
    private suspend fun TestScope.startWithForsenShown() {
        twitch.logIn("1")
        visible.value = false
        start()
        advanceTimeBy(10_000)
        streams.live = setOf("forsen")
        nextLook()
        assertEquals(setOf("forsen"), phone.shown)
    }

    private fun TestScope.nextLook() = advanceTimeBy(3 * 60_000L)

    @Test
    fun theNotificationGoesOnceTheStreamHasEnded() = runTest {
        startWithForsenShown()
        repeat(20) { nextLook() }
        assertEquals("for as long as the stream runs", setOf("forsen"), phone.shown)

        streams.end("forsen")
        nextLook()
        assertEquals("one look can miss a running stream", setOf("forsen"), phone.shown)
        nextLook()
        assertEquals(emptySet<String>(), phone.shown)

        streams.live = setOf("forsen")
        nextLook()
        assertEquals("the next stream is told", listOf("forsen", "forsen"), notified)
        assertEquals(setOf("forsen"), phone.shown)
    }

    @Test
    fun aStreamMissingFromSingleLooksKeepsItsNotification() = runTest {
        startWithForsenShown()
        repeat(5) {
            streams.live = emptySet()
            nextLook()
            streams.live = setOf("forsen")
            nextLook()
        }
        assertEquals(setOf("forsen"), phone.shown)
        assertEquals("nor is it told again", listOf("forsen"), notified)
    }

    @Test
    fun noAnswerFromTwitchDoesNotCountAsTheEnd() = runTest {
        startWithForsenShown()
        streams.live = emptySet()
        nextLook()
        withoutNetwork(60 * 60_000L) { streams.live = setOf("forsen") }
        nextLook()
        assertEquals(setOf("forsen"), phone.shown)

        withoutNetwork(60 * 60_000L) { streams.end("forsen") }
        nextLook()
        assertEquals(setOf("forsen"), phone.shown)
        nextLook()
        assertEquals(emptySet<String>(), phone.shown)
    }

    @Test
    fun aStreamThatStartsAgainAMomentLaterIsShownAsTheNewOne() = runTest {
        startWithForsenShown()
        streams.end("forsen")
        nextLook()
        streams.live = setOf("forsen")
        repeat(5) { nextLook() }
        assertEquals(setOf("forsen"), phone.shown)
        assertEquals(listOf("forsen", "forsen"), notified)
    }

    @Test
    fun notificationsFromBeforeARestartGoToo() = runTest {
        phone.shown = setOf("forsen", "xqc", "lirik")
        twitch.logIn("1")
        visible.value = false
        val store = MemoryStore(LIST)
        ChannelRepository(store, twitch.helix, backgroundScope).setLiveAlert("lirik", enabled = true)
        streams.live = setOf("xqc")
        start(store)
        advanceTimeBy(1_000)
        assertEquals("after one look", setOf("forsen", "xqc", "lirik"), phone.shown)
        nextLook()
        assertEquals("a followed channel's as well", setOf("xqc"), phone.shown)
        assertEquals(emptyList<String>(), notified)
    }

    @Test
    fun aFollowedChannelKeepsItsNotificationWhileItIsLive() = runTest {
        phone.shown = setOf("lirik")
        twitch.logIn("1")
        val store = MemoryStore(LIST)
        ChannelRepository(store, twitch.helix, backgroundScope).setLiveAlert("lirik", enabled = true)
        streams.followedLive = setOf("lirik")
        start(store)
        repeat(5) { nextLook() }
        assertEquals(setOf("lirik"), phone.shown)
    }

    @Test
    fun aChannelTwitchCouldNotBeAskedAboutKeepsItsNotification() = runTest {
        phone.shown = setOf("lirik")
        val withoutFollows = FakeTwitchLogin(scopes = emptySet())
        withoutFollows.logIn("1")
        val store = MemoryStore(LIST)
        ChannelRepository(store, withoutFollows.helix, backgroundScope).setLiveAlert("lirik", enabled = true)
        alerts(store, login = withoutFollows).start()
        repeat(5) { nextLook() }
        assertTrue("it looked", streams.asked.isNotEmpty())
        assertEquals(setOf("lirik"), phone.shown)
    }

    @Test
    fun aChannelThatNoLongerNotifiesTakesItsNotificationAlong() = runTest {
        startWithForsenShown()
        streams.live = setOf("forsen", "xqc")
        nextLook()
        assertEquals(setOf("forsen", "xqc"), phone.shown)
        channels.remove("forsen")
        channels.setLiveAlert("xqc", enabled = false)
        repeat(3) { nextLook() }
        assertEquals(emptySet<String>(), phone.shown)
        val asked = streams.asked.size
        repeat(3) { nextLook() }
        assertEquals("nothing left to ask about", asked, streams.asked.size)
    }

    @Test
    fun turnedOffLiveNotificationsGoAtOnce() = runTest {
        phone.shown = setOf("forsen", "lirik")
        twitch.logIn("1")
        visible.value = false
        streams.live = setOf("forsen")
        val saved = MemoryStore()
        val settings = SettingsRepository(saved, backgroundScope)
        start(settingsStore = saved)
        advanceTimeBy(1_000)
        assertEquals(setOf("forsen", "lirik"), phone.shown)
        settings.setLiveNotifications(false)
        advanceTimeBy(1_000)
        assertEquals("nobody would look whether they end", emptySet<String>(), phone.shown)
    }

    @Test
    fun loggedOutTheyGoAsWellAndAnotherAccountKeepsThoseOfTheList() = runTest {
        twitch.logIn("2")
        twitch.logIn("1")
        phone.shown = setOf("forsen")
        streams.live = setOf("forsen")
        start()
        nextLook()
        twitch.auth.switchTo("2")
        repeat(3) { nextLook() }
        assertEquals("still live", setOf("forsen"), phone.shown)
        // The other account takes over first.
        repeat(2) { twitch.auth.logout() }
        advanceTimeBy(1_000)
        assertEquals(emptySet<String>(), phone.shown)
    }

    private companion object {
        val LIST = preferencesOf(stringPreferencesKey("channels") to "forsen,xqc")
    }
}
