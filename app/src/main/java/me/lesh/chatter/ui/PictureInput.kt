package me.lesh.chatter.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureFiles
import me.lesh.chatter.upload.PictureTooLargeException
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.util.runCatchingCancellable
import java.io.File

/** Hands a private copy from the camera, picker or share sheet to the send screen. */
internal class PictureInput(
    private val scope: CoroutineScope,
    private val files: PictureFiles,
    private val open: (List<Picture>, channel: String?, UploadTarget?, replyTo: ChatItem?) -> Unit,
    /** The [PictureSender.session] of the pictures open on the send screen; null while it is closed. */
    private val openSession: () -> Int?,
    private val add: (List<Picture>, session: Int) -> Unit,
    private val room: () -> Int,
    /** Tells on the send screen, which the chat's messages do not reach once it has opened. */
    private val tellOnScreen: (UiMessage) -> Unit,
    private val channels: StateFlow<List<String>>,
    private val sendChannel: () -> String?,
    private val replyTo: () -> ChatItem?,
    private val removeInfo: suspend () -> Boolean,
    private val shrink: suspend () -> Boolean,
    private val defaultUploader: suspend () -> UploadTarget?,
    private val tell: suspend (UiMessage) -> Unit,
) {
    /**
     * Opens the send screen with the [uris] shared from another app, which start over even when
     * pictures are open, and without the reply started in the input. The pictures are copied first:
     * the right to read a shared one ends with the activity that got it.
     */
    fun openShared(uris: List<Uri>) {
        AppLog.d("Upload", "${uris.size} pictures came in")
        openCopied(uris.map { uri -> { removeInfo, shrink -> files.copy(uri, removeInfo, shrink) } }, startOver = true)
    }

    /** Opens the send screen with the [uris] picked in the input, or adds them to the pictures open there. */
    fun openPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        AppLog.d("Upload", "${uris.size} pictures were picked")
        openCopied(uris.map { uri -> { removeInfo, shrink -> files.copy(uri, removeInfo, shrink) } }, startOver = false)
    }

    /** A new empty file for the camera app to write a photo taken in the input into; see [openPhoto]. */
    fun photoTarget(): File = files.photoTarget()

    /**
     * Opens the send screen with the [photo] the camera app took, or adds it to the pictures open
     * there; with none taken, [taken] is false.
     */
    fun openPhoto(photo: File, taken: Boolean) {
        if (!taken) {
            files.discardPhoto(photo)
            return
        }
        AppLog.d("Upload", "A photo was taken")
        openCopied(listOf { removeInfo, shrink -> files.copyPhoto(photo, removeInfo, shrink) }, startOver = false) { files.discardPhoto(photo) }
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

    private var shares = 0

    /** Pictures being copied in, which join the ones open in [session]. */
    private class Incoming(val count: Int, val session: Int?) {
        var takesTooLong by mutableStateOf(false)
    }

    private val incoming = mutableStateListOf<Incoming>()

    /** How many pictures the message open on the send screen still waits for. */
    val awaited: Int get() = openSession()?.let { open -> incoming.filter { it.session == open && !it.takesTooLong }.sumOf { it.count } } ?: 0

    /** An app that never hands its picture over must not keep the rest from being sent. */
    private suspend fun endWait(late: Incoming) {
        delay(LONGEST_WAIT_MS)
        val waited = openSession().let { it != null && it == late.session }
        late.takesTooLong = true
        if (waited) tellOnScreen(UiMessage(R.string.picture_still_loading, tone = PillTone.Warning))
    }

    /**
     * Copies what fits into the message, one after another; each of [copies] gets whether to remove
     * the picture info and whether to shrink a picture that is too large. [leftOut] runs when some
     * do not fit. What could not be copied is named once, and the rest opens anyway.
     */
    private fun openCopied(copies: List<suspend (removeInfo: Boolean, shrink: Boolean) -> Picture>, startOver: Boolean, leftOut: () -> Unit = {}) {
        val share = if (startOver) ++shares else shares
        // The user may go on to another chat while large pictures are copied.
        val cameInFor = sendChannel()
        val answered = replyTo()
        val session = if (startOver) null else openSession()
        val fits = if (session != null) room() else PictureSender.MAX_PICTURES
        val batch = Incoming(copies.size.coerceAtMost(fits), session)
        incoming += batch
        val waiting = scope.launch { endWait(batch) }
        scope.launch {
            val removeInfo = removeInfo()
            val shrink = shrink()
            var failure: Throwable? = null
            val copied = copies.take(fits).mapNotNull { copy ->
                runCatchingCancellable { copy(removeInfo, shrink) }
                    .onFailure {
                        AppLog.w("Upload", "A picture could not be copied in", it)
                        failure = failure ?: it
                    }
                    .getOrNull()
            }
            // Shared again while these were copied: the newer share is on screen.
            if (startOver && share != shares) return@launch copied.forEach(files::discard)
            if (copies.size > fits) leftOut()
            if (copied.isNotEmpty()) {
                // A share that started over or a close during the copy changes the session, and
                // the pictures copied for the old one are let go.
                if (session != null) {
                    add(copied, session)
                } else {
                    // In the same chat the reply may have been cancelled meanwhile. When the picture
                    // started the app, no chat was open yet; one is by now.
                    val answer = if (cameInFor == null || cameInFor == sendChannel()) replyTo() else answered
                    open(copied, pictureChannel(cameInFor), defaultUploader(), answer.takeUnless { startOver })
                }
            }
            // Pictures that joined a message which made way meanwhile wait with it.
            val onScreen = copied.isNotEmpty() && (session == null || session == openSession())
            if (onScreen) _opened.value = true
            val notice = when {
                failure != null -> UiMessage(if (failure is PictureTooLargeException) R.string.picture_too_large else R.string.picture_unreadable)
                copies.size > fits -> UiMessage(R.string.picture_limit, "${PictureSender.MAX_PICTURES}", PillTone.Warning)
                else -> null
            } ?: return@launch
            if (onScreen) tellOnScreen(notice) else tell(notice)
        }.invokeOnCompletion {
            waiting.cancel()
            incoming -= batch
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

    /** [cameInFor] unless it was removed, then the channel the input writes to, else the first one; null before any is open. */
    private fun pictureChannel(cameInFor: String?): String? = channels.value.let { open ->
        cameInFor?.takeIf { it in open } ?: sendChannel()?.takeIf { it in open } ?: open.firstOrNull()
    }

    companion object {
        /** Long enough for a photo that first comes down from the cloud. */
        const val LONGEST_WAIT_MS = 15_000L
    }
}
