package me.lesh.chatter.ui.settings

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.ai.ModelState
import me.lesh.chatter.crash.DeviceInfo
import me.lesh.chatter.settings.EmoteSize
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.chat.GlideWatch
import me.lesh.chatter.util.AppIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Changing settings, also when the user leaves them at once. */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    private var updateChecks = 0
    private val glideWatch = GlideWatch()
    private val told = mutableListOf<UiMessage>()

    private fun TestScope.repository() = SettingsRepository(MemoryStore(), backgroundScope)

    private fun TestScope.viewModel(repository: SettingsRepository) = SettingsViewModel(
        repository = repository,
        images = { error("no pictures here") },
        appIcon = MutableStateFlow(AppIcon.entries.first()),
        changeAppIcon = {},
        onDeviceModel = MutableStateFlow(ModelState.Unsupported),
        prepareModel = {},
        checkForUpdate = { updateChecks++ },
        device = DeviceInfo("1.0", 1, "17", 37, "Phone"),
        tell = { told += it },
        lastingScope = backgroundScope,
        glideWatch = glideWatch,
    )

    @Test
    fun turningSmoothScrollingOffAndOnEndsItsPause() = runTest {
        val vm = viewModel(repository())
        repeat(100) { glideWatch.onGlide(frames = 4, late = 4) }
        assertEquals(true, vm.smoothScrollingPaused.value)

        vm.setSmoothScrolling(false)
        vm.setSmoothScrolling(true)

        assertEquals(false, vm.smoothScrollingPaused.value)
    }

    @Test
    fun aChangeIsStoredEvenIfTheUserLeavesRightAway() = runTest {
        val repository = repository()
        val vm = viewModel(repository)
        val store = ViewModelStore().apply { put("settings", vm) }

        vm.setEmoteSize(EmoteSize.Large)
        store.clear()
        runCurrent()

        assertEquals(EmoteSize.Large, repository.stored().emoteSize)
    }

    @Test
    fun theLastOfSeveralQuickChangesWins() = runTest {
        val repository = repository()
        val vm = viewModel(repository)

        repeat(20) { vm.setPureBlack(it % 2 == 0) }
        vm.setPureBlack(true)
        runCurrent()

        assertTrue(repository.stored().pureBlack)
    }

    @Test
    fun aKeywordAlreadyThereIsNotAddedAgain() = runTest {
        val repository = repository()
        val vm = viewModel(repository)

        vm.addMentionKeyword("Tea, coffee")
        vm.addMentionKeyword("tea, , juice, JUICE")
        runCurrent()

        assertEquals(listOf("Tea", "coffee", "juice"), repository.stored().mentionKeywords)
    }

    @Test
    fun aFullListIsReportedEvenIfTheUserLeavesRightAway() = runTest {
        val vm = viewModel(repository())

        vm.addMuteKeyword((0..5_000).joinToString(",") { "word$it" })
        ViewModelStore().apply { put("settings", vm) }.clear()
        runCurrent()

        assertEquals(listOf(UiMessage(R.string.list_full)), told)
    }

    @Test
    fun anImageHostWithoutADotIsRefusedAndTheRestIsAdded() = runTest {
        val repository = repository()
        val vm = viewModel(repository)

        vm.addImageHost("com, pictures.example")
        runCurrent()

        assertEquals(listOf(UiMessage(R.string.settings_image_hosts_invalid)), told)
        val hosts = repository.stored().imageHosts
        assertTrue("pictures.example" in hosts)
        assertTrue("com" !in hosts)
    }

    @Test
    fun turningTheUpdateCheckOnLooksAtOnce() = runTest {
        val vm = viewModel(repository())

        vm.setUpdateCheck(false)
        runCurrent()
        assertEquals(0, updateChecks)

        vm.setUpdateCheck(true)
        runCurrent()
        assertEquals(1, updateChecks)
    }
}
