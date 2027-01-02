package me.lesh.chatter.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.settings.MobileData
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PlayUpdateRepositoryTest {
    private val store = MemoryStore()
    private var asked = 0
    private var onPlay: suspend () -> Int? = { 23 }
    private var now = 1_000_000_000_000

    private fun TestScope.updates(installed: Int = 22, settings: SettingsRepository = SettingsRepository(store, backgroundScope)) =
        PlayUpdateRepository(
            newerVersion = {
                asked++
                onPlay()
            },
            settings,
            installed,
            savesData = { it == MobileData.SaveData },
            backgroundScope,
            clock = { now },
        )

    private fun TestScope.check(updates: PlayUpdateRepository) {
        updates.checkIfDue()
        advanceTimeBy(60_000)
        runCurrent()
    }

    @Test
    fun tellsOfAnUpdateUntilItIsInstalled() = runTest {
        val updates = updates()
        check(updates)
        assertEquals(PlayUpdate(23, hiddenInChat = false), updates.available.value)

        val updated = updates(installed = 23)
        runCurrent()
        assertNull(updated.available.value)
    }

    @Test
    fun hidingLastsUntilTheNextVersion() = runTest {
        val settings = SettingsRepository(store, backgroundScope)
        val updates = updates(settings = settings)
        check(updates)
        updates.hideInChat()
        runCurrent()
        assertEquals(PlayUpdate(23, hiddenInChat = true), updates.available.value)

        settings.setPlayUpdate(24, checkedAt = 0)
        runCurrent()
        assertEquals(PlayUpdate(24, hiddenInChat = false), updates.available.value)
    }

    @Test
    fun asksOnceADay() = runTest {
        val updates = updates()
        check(updates)
        check(updates)
        assertEquals(1, asked)

        now += UpdateCheck.INTERVAL_MS
        check(updates)
        assertEquals(2, asked)
    }

    @Test
    fun forgetsAnUpdatePlayTookBack() = runTest {
        val settings = SettingsRepository(store, backgroundScope)
        settings.setPlayUpdate(23, checkedAt = 0)
        onPlay = { null }
        val updates = updates(settings = settings)
        check(updates)
        assertNull(updates.available.value)
    }

    @Test
    fun asksAgainAnHourAfterAFailedOrMissingAnswer() = runTest {
        val updates = updates()
        onPlay = { throw IOException("no Play Store") }
        check(updates)
        check(updates)
        assertEquals("Not each time the chat comes on screen", 1, asked)

        now += HOUR_MS
        onPlay = { CompletableDeferred<Int>().await() }
        check(updates)
        now += HOUR_MS
        onPlay = { 23 }
        check(updates)
        assertEquals(3, asked)
        assertEquals(23, updates.available.value?.versionCode)
    }

    @Test
    fun staysQuietWhileTheCheckIsOffOrDataIsSaved() = runTest {
        val settings = SettingsRepository(store, backgroundScope)
        val updates = updates(settings = settings)
        settings.setUpdateCheck(false)
        check(updates)
        settings.setUpdateCheck(true)
        settings.setMobileData(MobileData.SaveData)
        check(updates)
        assertEquals(0, asked)
    }

    @Test
    fun turningTheCheckOffWhileItWaitsStillCounts() = runTest {
        val settings = SettingsRepository(store, backgroundScope)
        val updates = updates(settings = settings)
        updates.checkIfDue()
        runCurrent()
        settings.setUpdateCheck(false)
        check(updates)
        assertEquals(0, asked)
    }

    @Test
    fun hidesAKnownUpdateOnceTheCheckIsTurnedOff() = runTest {
        val settings = SettingsRepository(store, backgroundScope)
        val updates = updates(settings = settings)
        check(updates)
        settings.setUpdateCheck(false)
        runCurrent()
        assertNull(updates.available.value)
    }

    private companion object {
        const val HOUR_MS = 60 * 60 * 1000L
    }
}
