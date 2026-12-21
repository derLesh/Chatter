package me.lesh.chatter.ui.settings

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.upload.CustomUploader
import me.lesh.chatter.upload.PresetUploader
import me.lesh.chatter.upload.RecentUpload
import me.lesh.chatter.upload.UploadHost
import me.lesh.chatter.upload.UploaderSetup
import me.lesh.chatter.util.runCatchingCancellable
import java.util.UUID

// The sites pictures are uploaded to, and the pictures uploaded lately.

/** The upload sites, the user's own ones and the keys given to the preset ones. */
val MainViewModel.uploaderSetup: StateFlow<UploaderSetup> get() = c.uploaders.setup

/** Gives a preset site the user's key, or takes it back with a blank one. */
fun MainViewModel.setUploaderKey(preset: PresetUploader, key: String) = viewModelScope.launch {
    c.uploaders.update { setup ->
        val trimmed = key.trim()
        setup.copy(keys = if (trimmed.isEmpty()) setup.keys - preset.id else setup.keys + (preset.id to trimmed))
    }
}

/** Adds a site of the user's own, or replaces the one with the same id; returns its id. */
fun MainViewModel.saveCustomUploader(id: String?, host: UploadHost): String {
    val saved = CustomUploader(id ?: UUID.randomUUID().toString(), host)
    viewModelScope.launch {
        c.uploaders.update { setup -> setup.copy(custom = setup.custom.filterNot { it.id == saved.id } + saved) }
    }
    return saved.id
}

fun MainViewModel.removeCustomUploader(id: String) = viewModelScope.launch {
    c.uploaders.update { setup -> setup.copy(custom = setup.custom.filterNot { it.id == id }) }
    if (settings.value.uploader == id) c.settings.setUploader(PresetUploader.Nuuls.id)
}

/** The last pictures uploaded, newest first. */
val MainViewModel.recentUploads: StateFlow<List<RecentUpload>> get() = c.uploadHistory.uploads

fun MainViewModel.uploadPreview(upload: RecentUpload) = c.uploadHistory.preview(upload)

/**
 * Deletes [upload] from its site and from the list. A site the user set up only gets its
 * deletion page opened, by the caller; the entry then leaves the list here.
 */
fun MainViewModel.deleteUpload(upload: RecentUpload) {
    val inBrowser = upload.deletion?.inBrowser ?: return
    viewModelScope.launch {
        val deleted = inBrowser || c.uploadHistory.decryptedDeletion(upload.id)
            ?.let { runCatchingCancellable { c.imageUploader.delete(it) }.getOrDefault(false) } == true
        if (deleted) c.uploadHistory.remove(upload.id) else tell(UiMessage(R.string.upload_delete_failed))
    }
}

fun MainViewModel.setRecentUploadsKept(v: Int) = viewModelScope.launch {
    c.settings.setRecentUploadsKept(v)
    c.uploadHistory.keepAtMost(v)
}
