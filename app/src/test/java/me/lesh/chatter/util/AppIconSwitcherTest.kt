package me.lesh.chatter.util

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.channels.ChannelIdentity
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** The launcher icon from the start on, with a season running, and the shortcuts that depend on it. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppIconSwitcherTest {
    private class FakeLauncher(var icon: AppIcon) : LauncherIcon {
        val set = mutableListOf<AppIcon>()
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

    private fun TestScope.settings(store: DataStore<Preferences> = stored) = SettingsRepository(store, backgroundScope)

    private fun TestScope.switcher(
        launcher: LauncherIcon,
        settings: SettingsRepository = settings(),
        awaitWindow: suspend () -> Unit = {},
    ) = AppIconSwitcher(
        launcher,
        settings,
        backgroundScope,
        awaitWindow,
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
        assertEquals("shown before the settings are read", AppIcon.Christmas, switcher.current.value)

        slow.read.complete(Unit)
        runCurrent()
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
        assertEquals(emptyList<AppIcon>(), launcher.set)
    }

    @Test
    fun aSeasonWaitsForTheWindowOfAnAppBeingOpened() = runTest {
        val launcher = FakeLauncher(AppIcon.Teal)
        val window = CompletableDeferred<Unit>()
        val switcher = switcher(launcher, awaitWindow = window::await)
        switcher.start()
        runCurrent()
        assertEquals(emptyList<AppIcon>(), launcher.set)
        assertEquals("the icon shows before that", AppIcon.Teal, switcher.current.value)
        window.complete(Unit)
        runCurrent()
        assertEquals(AppIcon.Christmas, switcher.current.value)
    }

    @Test
    fun switchingSeasonsOffBringsTheOwnIconBack() = runTest {
        val launcher = FakeLauncher(AppIcon.Teal)
        val settings = settings()
        val switcher = switcher(launcher, settings)
        switcher.start()
        runCurrent()
        assertEquals(AppIcon.Christmas, switcher.current.value)

        settings.setSeasonalAppIcons(false)
        runCurrent()
        assertEquals(AppIcon.Teal, switcher.current.value)
        assertEquals(listOf(AppIcon.Christmas, AppIcon.Teal), launcher.set)
    }

    @Test
    fun anIconPickedDuringTheSeasonStays() = runTest {
        val launcher = FakeLauncher(AppIcon.Teal)
        val switcher = switcher(launcher)
        switcher.start()
        runCurrent()
        switcher.pick(AppIcon.Red)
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
