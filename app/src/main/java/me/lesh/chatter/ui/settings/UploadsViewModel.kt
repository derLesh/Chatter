package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.R
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.screenViewModel
import me.lesh.chatter.upload.CustomUploader
import me.lesh.chatter.upload.Deletion
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.RecentUpload
import me.lesh.chatter.upload.UploadHistory
import me.lesh.chatter.upload.UploadHost
import me.lesh.chatter.upload.UploaderSetup
import me.lesh.chatter.upload.UploaderStore
import me.lesh.chatter.util.runCatchingCancellable
import java.io.File
import java.util.UUID

/** The sites pictures are uploaded to, and the pictures uploaded lately. */
internal class UploadsViewModel(
    private val uploaders: UploaderStore,
    private val history: UploadHistory,
    private val settings: SettingsRepository,
    /** Asks the site to delete a picture; false when it refused. */
    private val deleteFromSite: suspend (Deletion) -> Boolean,
    private val images: () -> ImageLoader,
    private val tell: suspend (UiMessage) -> Unit,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    val imageLoader: ImageLoader get() = images()

    /** The upload sites, the user's own ones and the keys given to the preset ones. */
    val setup: StateFlow<UploaderSetup> = uploaders.setup

    /** The last pictures uploaded, newest first. */
    val recent: StateFlow<List<RecentUpload>> = history.uploads

    val deleting: StateFlow<Set<String>> = history.deleting

    fun preview(upload: RecentUpload): File = history.preview(upload)

    /** Gives a preset site the user's key, or takes it back with a blank one. */
    fun setKey(preset: PresetUploader, key: String) {
        lastingScope.launchOnMain {
            uploaders.update { setup ->
                val trimmed = key.trim()
                setup.copy(keys = if (trimmed.isEmpty()) setup.keys - preset.id else setup.keys + (preset.id to trimmed))
            }
        }
    }

    /** Adds a site of the user's own, or replaces the one with the same id; returns its id. */
    fun saveCustom(id: String?, host: UploadHost): String {
        val saved = CustomUploader(id ?: UUID.randomUUID().toString(), host)
        lastingScope.launchOnMain {
            uploaders.update { setup -> setup.copy(custom = setup.custom.filterNot { it.id == saved.id } + saved) }
        }
        return saved.id
    }

    fun removeCustom(id: String) {
        lastingScope.launchOnMain {
            uploaders.update { setup -> setup.copy(custom = setup.custom.filterNot { it.id == id }) }
            if (settings.settings.value.uploader == id) settings.setUploader(PresetUploader.Nuuls.id)
        }
    }

    /**
     * Deletes [upload] from its site and from the list. A site the user set up only gets its
     * deletion page opened, by the caller; the entry then leaves the list here.
     */
    fun delete(upload: RecentUpload) {
        val inBrowser = upload.deletion?.inBrowser ?: return
        lastingScope.launchOnMain {
            history.deleteOnce(upload.id) {
                val deleted = inBrowser || history.decryptedDeletion(upload.id)
                    ?.let { runCatchingCancellable { deleteFromSite(it) }.getOrDefault(false) } == true
                if (deleted) history.remove(upload.id) else tell(UiMessage(R.string.upload_delete_failed))
            }
        }
    }

    fun setKept(count: Int) {
        lastingScope.launchOnMain {
            settings.setRecentUploadsKept(count)
            history.keepAtMost(count)
        }
    }
}

@Composable
internal fun uploadsViewModel(tell: suspend (UiMessage) -> Unit): UploadsViewModel = screenViewModel { c ->
    UploadsViewModel(
        uploaders = c.uploaders,
        history = c.uploadHistory,
        settings = c.settings,
        deleteFromSite = c.imageUploader::delete,
        images = { c.imageLoader },
        tell = tell,
        lastingScope = c.scope,
    )
}
