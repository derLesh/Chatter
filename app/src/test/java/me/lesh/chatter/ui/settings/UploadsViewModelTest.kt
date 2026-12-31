package me.lesh.chatter.ui.settings

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.testing.MainDispatcher
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.upload.Deletion
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.UploadHistory
import me.lesh.chatter.upload.UploadHost
import me.lesh.chatter.upload.UploadedPicture
import me.lesh.chatter.upload.UploaderStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Deleting uploaded pictures, and the upload sites the user set up. */
@OptIn(ExperimentalCoroutinesApi::class)
class UploadsViewModelTest {
    @get:Rule
    val main = MainDispatcher()

    @get:Rule
    val folder = TemporaryFolder()

    private val told = mutableListOf<Int>()
    private val askedToDelete = mutableListOf<String>()
    private val host = UploadHost("https://img.example/upload", "file", "link")

    /** The site's answer to a deletion. */
    private var answer: suspend () -> Boolean = { true }

    private fun TestScope.history() = UploadHistory(
        folder.root.resolve("uploads"),
        backgroundScope,
        makePreview = { _, _ -> },
        io = StandardTestDispatcher(testScheduler),
        encrypt = { it },
        decrypt = { Decrypted.Plain(it) },
    )

    private suspend fun UploadHistory.addOne(deletion: Deletion?) =
        add(Picture(File("shared.png"), "image/png"), UploadedPicture("https://img.example/a.png", deletion), "Example")

    private fun TestScope.viewModel(history: UploadHistory, settings: SettingsRepository = SettingsRepository(MemoryStore(), backgroundScope)) =
        UploadsViewModel(
            uploaders = UploaderStore(
                folder.root.resolve("uploaders.json"),
                backgroundScope,
                io = StandardTestDispatcher(testScheduler),
                encrypt = { it },
                decrypt = { Decrypted.Plain(it) },
            ),
            history = history,
            settings = settings,
            deleteFromSite = {
                askedToDelete += it.url
                answer()
            },
            images = { error("no pictures here") },
            tell = { told += it.text },
            lastingScope = backgroundScope,
        )

    @Test
    fun aDeletedPictureLeavesTheListEvenIfTheUserLeft() = runTest {
        val history = history()
        val upload = history.addOne(Deletion("https://img.example/delete"))
        val vm = viewModel(history)
        val store = ViewModelStore().apply { put("uploads", vm) }
        val deleted = CompletableDeferred<Boolean>()
        answer = { deleted.await() }

        vm.delete(upload)
        runCurrent()
        store.clear()
        deleted.complete(true)
        runCurrent()

        assertEquals(listOf("https://img.example/delete"), askedToDelete)
        assertEquals(emptyList<Any>(), history.uploads.value)
    }

    @Test
    fun aPictureBeingDeletedIsNotAskedForAgain() = runTest {
        val history = history()
        val upload = history.addOne(Deletion("https://img.example/delete"))
        val firstAnswer = CompletableDeferred<Boolean>()
        // The site no longer knows the picture when asked a second time.
        answer = { askedToDelete.size == 1 && firstAnswer.await() }

        viewModel(history).delete(upload)
        runCurrent()
        assertEquals(setOf(upload.id), history.deleting.value)
        // Left and opened again meanwhile.
        viewModel(history).delete(upload)
        runCurrent()
        firstAnswer.complete(true)
        runCurrent()

        assertEquals(emptyList<Any>(), history.uploads.value)
        assertEquals("told nothing", emptyList<Int>(), told)
        assertEquals(1, askedToDelete.size)
        assertEquals(emptySet<String>(), history.deleting.value)
    }

    @Test
    fun aPictureTheSiteDidNotDeleteStaysAndIsReported() = runTest {
        val history = history()
        val upload = history.addOne(Deletion("https://img.example/delete"))
        val vm = viewModel(history)

        answer = { false }
        vm.delete(upload)
        runCurrent()
        answer = { throw IOException("offline") }
        vm.delete(upload)
        runCurrent()

        assertEquals(listOf(upload.id), history.uploads.value.map { it.id })
        assertEquals(listOf(R.string.upload_delete_failed, R.string.upload_delete_failed), told)
    }

    @Test
    fun aDeletionPageInTheBrowserIsNotAskedForHere() = runTest {
        val history = history()
        val upload = history.addOne(Deletion("https://img.example/delete", inBrowser = true))

        viewModel(history).delete(upload)
        runCurrent()

        assertEquals(emptyList<String>(), askedToDelete)
        assertEquals(emptyList<Any>(), history.uploads.value)
    }

    @Test
    fun removingTheChosenSiteGoesBackToThePresetOne() = runTest {
        val settings = SettingsRepository(MemoryStore(), backgroundScope)
        val vm = viewModel(history(), settings)
        val id = vm.saveCustom(null, host)
        settings.setUploader(id)
        runCurrent()
        assertEquals(listOf(id), vm.setup.value.custom.map { it.id })

        vm.removeCustom(id)
        runCurrent()

        assertEquals(emptyList<Any>(), vm.setup.value.custom)
        assertEquals(PresetUploader.Nuuls.id, settings.stored().uploader)
    }

    @Test
    fun aBlankKeyTakesTheKeyBack() = runTest {
        val vm = viewModel(history())
        val preset = PresetUploader.Nuuls

        vm.setKey(preset, "  secret ")
        runCurrent()
        assertEquals(mapOf(preset.id to "secret"), vm.setup.value.keys)

        vm.setKey(preset, " ")
        runCurrent()
        assertEquals(emptyMap<String, String>(), vm.setup.value.keys)
    }
}
