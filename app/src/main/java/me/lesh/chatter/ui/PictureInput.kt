package me.lesh.chatter.ui

import android.net.Uri
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureFiles
import me.lesh.chatter.upload.PictureTooLargeException
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.util.runCatchingCancellable

/** Hands a private copy from the camera, picker or share sheet to the send screen. */
internal class PictureInput(
    private val scope: CoroutineScope,
    private val files: PictureFiles,
    private val open: (Picture, String?, UploadTarget?) -> Unit,
    private val channels: StateFlow<List<String>>,
    private val sendChannel: () -> String?,
    private val removeInfo: () -> Boolean,
    private val defaultUploader: suspend () -> UploadTarget?,
    private val tell: suspend (UiMessage) -> Unit,
) {
    /**
     * Opens the send screen with [uri], shared from another app or picked in the input. The picture
     * is copied first: the right to read a shared one ends with the activity that got it.
     */
    fun openPicture(uri: Uri) {
        AppLog.d("Upload", "A picture came in")
        openCopied { files.copy(uri, removeInfo = it) }
    }

    /** A new empty file for the camera app to write a photo taken in the input into; see [openPhoto]. */
    fun photoTarget(): File = files.photoTarget()

    /** Opens the send screen with the [photo] the camera app took; with none taken, [taken] is false. */
    fun openPhoto(photo: File, taken: Boolean) {
        if (!taken) {
            files.discardPhoto(photo)
            return
        }
        AppLog.d("Upload", "A photo was taken")
        openCopied { files.copyPhoto(photo, removeInfo = it) }
    }

    /**
     * Says why taking a photo did not start: [blocked] once only Android's settings can allow the
     * camera, [noRoom] when the file for the photo could not be made, else no camera app.
     */
    fun cameraUnavailable(blocked: Boolean = false, noRoom: Boolean = false) {
        val text = when {
            blocked -> R.string.camera_refused
            noRoom -> R.string.picture_unreadable
            else -> R.string.camera_missing
        }
        scope.launch { tell(UiMessage(text)) }
    }

    /** [copy] gets whether to remove the picture info. */
    private fun openCopied(copy: suspend (Boolean) -> Picture) {
        scope.launch {
            runCatchingCancellable { copy(removeInfo()) }
                .onSuccess {
                    open(it, pictureChannel(), defaultUploader())
                    _opened.value = true
                }
                .onFailure {
                    AppLog.w("Upload", "The picture could not be copied in", it)
                    tell(UiMessage(if (it is PictureTooLargeException) R.string.picture_too_large else R.string.picture_unreadable))
                }
        }
    }

    /**
     * Set when a picture came in, so the settings close and the send screen is seen: a picture
     * shared while the app was left in the settings would otherwise wait underneath them. Cleared
     * once the settings are closed.
     */
    private val _opened = MutableStateFlow(false)
    val opened = _opened.asStateFlow()

    fun acknowledgeOpen() {
        _opened.value = false
    }

    /** The channel the input writes to, else the first one; null before any is open. */
    private fun pictureChannel(): String? = sendChannel()?.takeIf { it in channels.value } ?: channels.value.firstOrNull()
}
