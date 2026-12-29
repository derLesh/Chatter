package me.lesh.chatter.upload

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.SettingsBackup
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A backup says nothing about the uploads, so restoring one must not cost the links that delete them. */
@OptIn(ExperimentalCoroutinesApi::class)
class KeptUploadsAfterRestoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun aRestoredBackupLeavesTheUploadsOnTheList() = runTest {
        val settings = SettingsRepository(MemoryStore(), backgroundScope)
        settings.setRecentUploadsKept(1_000)
        val history = UploadHistory(
            dir = folder.newFolder(),
            scope = backgroundScope,
            keep = { settings.stored().recentUploadsKept },
            makePreview = { _, target -> target.writeText("preview") },
            io = StandardTestDispatcher(testScheduler),
            encrypt = { it },
            decrypt = { Decrypted.Plain(it) },
        )
        val picture = Picture(File("shared.png"), "image/png")
        repeat(60) { history.add(picture, UploadedPicture("https://kappalol.com/$it", null), "kappalol.com") }

        // From before the number could be set; one from a phone that never changed it says 50.
        val backup = SettingsBackup.decode("""{"app":"Chatter","version":3,"settings":{"fontSize":20}}""")
        settings.replaceAll(backup.settings!!)
        history.add(picture, UploadedPicture("https://kappalol.com/new", null), "kappalol.com")

        assertEquals(61, history.uploads.value.size)
    }

    @Test
    fun aBackupThatKeepsMoreUploadsIsFollowed() = runTest {
        val settings = SettingsRepository(MemoryStore(), backgroundScope)
        settings.setRecentUploadsKept(100)
        settings.replaceAll(Settings(recentUploadsKept = 500))
        assertEquals(500, settings.stored().recentUploadsKept)
    }
}
