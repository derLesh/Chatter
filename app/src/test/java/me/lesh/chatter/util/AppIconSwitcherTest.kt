package me.lesh.chatter.util

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.channels.ChannelIdentity
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The launcher icon from the start on, with a season running, and the shortcuts that depend on it. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppIconSwitcherTest {
    private class FakeLauncher(var icon: AppIcon) : LauncherIcon {
        val set = mutableListOf<AppIcon>()
        var closable = true
        override fun canCloseApp() = closable
        override fun current() = icon
        override fun set(icon: AppIcon) {
            this.icon = icon
            set += icon
        }
    }

    /** A store that answers only once [read] is completed, as the real one right after the start. */
    private class SlowStore(private val store: DataStore<Preferences>) : DataStore<Preferences> by store {
        val read = CompletableDeferred<Unit>()
        override val data = flow {
            read.await()
            emitAll(store.data)
        }
    }

    private val stored = MemoryStore()
    private val appVisible = MutableStateFlow(true)
    private var unfinished = false

    private fun TestScope.leaveApp() {
        appVisible.value = false
        advanceTimeBy(2.seconds)
    }

    private fun TestScope.settings(store: DataStore<Preferences> = stored) = SettingsRepository(store, backgroundScope)

    private fun TestScope.switcher(
        launcher: LauncherIcon,
        settings: SettingsRepository = settings(),
        process: CoroutineScope = backgroundScope,
    ) = AppIconSwitcher(
        launcher,
        settings,
        appVisible,
        hasUnfinished = { unfinished },
        process,
        today = { LocalDate.of(2026, 12, 24) },
        io = UnconfinedTestDispatcher(testScheduler),
    )

    @Test
    fun aSeasonalIconPickedByHandStaysWhileSeasonsAreOff() = runTest {
        settings().run {
            setSeasonalAppIcons(false)
            setOwnAppIcon(AppIcon.Dark.name)
        }
        val launcher = FakeLauncher(AppIcon.Christmas)
        val slow = SlowStore(stored)
        val switcher = switcher(launcher, settings(slow))
        switcher.start()
        runCurrent()
        assertEquals("shown before the settings are read", AppIcon.Christmas, switcher.chosen.value)

        slow.read.complete(Unit)
        runCurrent()
        appVisible.value = false
        advanceTimeBy(2.minutes)
        assertEquals(emptyList<AppIcon>(), launcher.set)
        assertEquals(AppIcon.Christmas, switcher.current.value)
    }

    @Test
    fun noSeasonSetsItsIconBeforeTheSettingsAreRead() = runTest {
        settings().setSeasonalAppIcons(false)
        val launcher = FakeLauncher(AppIcon.Dark)
        val slow = SlowStore(stored)
        switcher(launcher, settings(slow)).start()
        runCurrent()
        slow.read.complete(Unit)
        runCurrent()
        assertNull("the season was never looked at", settings().lastAutoAppIcon())
        appVisible.value = false
        advanceTimeBy(2.minutes)
        assertEquals(emptyList<AppIcon>(), launcher.set)
    }

    @Test
    fun aPickedIconWaitsUntilTheAppIsLeft() = runTest {
        settings().setSeasonalAppIcons(false)
        val launcher = FakeLauncher(AppIcon.Teal)
        val switcher = switcher(launcher)
        switcher.start()
        runCurrent()
        switcher.pick(AppIcon.Red)
        advanceTimeBy(1.hours)
        assertEquals("the picker shows it right away", AppIcon.Red, switcher.chosen.value)
        assertEquals("shortcuts still go through the old one", AppIcon.Teal, switcher.current.value)
        assertEquals(emptyList<AppIcon>(), launcher.set)

        leaveApp()
        assertEquals(listOf(AppIcon.Red), launcher.set)
        assertEquals(AppIcon.Red, switcher.current.value)
    }

    @Test
    fun comingStraightBackKeepsTheAppOpen() = runTest {
        settings().setSeasonalAppIcons(false)
        val launcher = FakeLauncher(AppIcon.Teal)
        val switcher = switcher(launcher)
        switcher.start()
        runCurrent()
        switcher.pick(AppIcon.Red)
        appVisible.value = false
        advanceTimeBy(500.milliseconds)
        appVisible.value = true
        advanceTimeBy(1.hours)
        assertEquals(emptyList<AppIcon>(), launcher.set)
    }

    @Test
    fun pickingTheOldIconAgainChangesNothing() = runTest {
        settings().setSeasonalAppIcons(false)
        val launcher = FakeLauncher(AppIcon.Teal)
        val switcher = switcher(launcher)
        switcher.start()
        runCurrent()
        switcher.pick(AppIcon.Red)
        switcher.pick(AppIcon.Teal)
        leaveApp()
        assertEquals(emptyList<AppIcon>(), launcher.set)
        assertNull(settings().pendingAppIcon())
    }

    @Test
    fun anOpenFilePickerOrALockedPhonePutsTheChangeOff() = runTest {
        settings().setSeasonalAppIcons(false)
        val launcher = FakeLauncher(AppIcon.Teal).apply { closable = false }
        val switcher = switcher(launcher)
        switcher.start()
        runCurrent()
        switcher.pick(AppIcon.Red)
        leaveApp()
        assertEquals(emptyList<AppIcon>(), launcher.set)

        launcher.closable = true
        advanceTimeBy(2.minutes)
        assertEquals(listOf(AppIcon.Red), launcher.set)
    }

    @Test
    fun aDraftOrALoginPutsTheChangeOff() = runTest {
        settings().setSeasonalAppIcons(false)
        unfinished = true
        val launcher = FakeLauncher(AppIcon.Teal)
        val switcher = switcher(launcher)
        switcher.start()
        runCurrent()
        switcher.pick(AppIcon.Red)
        leaveApp()
        advanceTimeBy(1.hours)
        assertEquals(emptyList<AppIcon>(), launcher.set)

        appVisible.value = true
        unfinished = false
        leaveApp()
        assertEquals(listOf(AppIcon.Red), launcher.set)
    }

    @Test
    fun openingTheAppAsAnOverdueWaitEndsKeepsItOpen() = runTest {
        val launcher = FakeLauncher(AppIcon.Teal)
        switcher(launcher).start()
        appVisible.value = false
        // What a frozen app does on being opened: the minute is over, the window not there yet.
        advanceTimeBy(1.minutes + 2.seconds)
        appVisible.value = true
        advanceTimeBy(1.hours)
        assertEquals(emptyList<AppIcon>(), launcher.set)
    }

    @Test
    fun aLookIntoAnotherAppKeepsTheAppOpenInASeason() = runTest {
        val launcher = FakeLauncher(AppIcon.Teal)
        switcher(launcher).start()
        appVisible.value = false
        advanceTimeBy(50.seconds)
        appVisible.value = true
        advanceTimeBy(1.hours)
        assertEquals(emptyList<AppIcon>(), launcher.set)
    }

    @Test
    fun aPickOutlivesTheProcess() = runTest {
        settings().setSeasonalAppIcons(false)
        val launcher = FakeLauncher(AppIcon.Teal)
        val process = CoroutineScope(backgroundScope.coroutineContext + Job())
        switcher(launcher, process = process).run {
            start()
            runCurrent()
            pick(AppIcon.Red)
        }
        process.cancel()
        val switcher = switcher(launcher)
        switcher.start()
        runCurrent()
        assertEquals(AppIcon.Red, switcher.chosen.value)
        appVisible.value = false
        advanceTimeBy(2.minutes)
        assertEquals(listOf(AppIcon.Red), launcher.set)
        assertNull(settings().pendingAppIcon())
    }

    @Test
    fun aSeasonDueAtTheStartLetsTheAppOpenFirst() = runTest {
        appVisible.value = false
        val launcher = FakeLauncher(AppIcon.Teal)
        switcher(launcher).start()
        advanceTimeBy(10.seconds)
        appVisible.value = true
        advanceTimeBy(1.hours)
        assertEquals(emptyList<AppIcon>(), launcher.set)
        appVisible.value = false
        advanceTimeBy(2.minutes)
        assertEquals(listOf(AppIcon.Christmas), launcher.set)
    }

    @Test
    fun aSeasonComesWithoutTheAppBeingOpened() = runTest {
        appVisible.value = false
        val launcher = FakeLauncher(AppIcon.Teal)
        switcher(launcher).start()
        advanceTimeBy(2.minutes)
        assertEquals(listOf(AppIcon.Christmas), launcher.set)
    }

    @Test
    fun switchingSeasonsOffBringsTheOwnIconBack() = runTest {
        val launcher = FakeLauncher(AppIcon.Teal)
        val settings = settings()
        val switcher = switcher(launcher, settings)
        switcher.start()
        appVisible.value = false
        advanceTimeBy(2.minutes)
        assertEquals(AppIcon.Christmas, switcher.current.value)

        settings.setSeasonalAppIcons(false)
        advanceTimeBy(2.seconds)
        assertEquals(AppIcon.Teal, switcher.current.value)
        assertEquals(listOf(AppIcon.Christmas, AppIcon.Teal), launcher.set)

        settings.setSeasonalAppIcons(true)
        advanceTimeBy(2.minutes)
        assertEquals(AppIcon.Christmas, switcher.current.value)
    }

    @Test
    fun anIconPickedDuringTheSeasonStays() = runTest {
        val launcher = FakeLauncher(AppIcon.Teal)
        val switcher = switcher(launcher)
        switcher.start()
        runCurrent()
        switcher.pick(AppIcon.Red)
        leaveApp()
        // Two hourly looks later.
        testScheduler.advanceTimeBy(2 * 3_600_000L + 1)
        runCurrent()
        assertEquals(AppIcon.Red, launcher.icon)
        assertEquals(AppIcon.Red, switcher.current.value)
    }

    @Test
    fun theShortcutsArePublishedAgainForEveryNewIcon() = runTest {
        val channels = listOf(ChannelIdentity("forsen", "Forsen", avatarUrl = null))
        val icon = MutableStateFlow<AppIcon?>(null)
        val published = mutableListOf<Pair<List<ChannelIdentity>, Boolean>>()
        backgroundScope.launch { shortcutContents(flowOf(channels), flowOf(true), icon).collect { published += it } }
        runCurrent()
        assertNull("not through an alias nobody has read yet", published.firstOrNull())

        icon.value = AppIcon.Dark
        runCurrent()
        icon.value = AppIcon.Christmas
        runCurrent()
        assertEquals(List(2) { channels to true }, published)
    }
}
