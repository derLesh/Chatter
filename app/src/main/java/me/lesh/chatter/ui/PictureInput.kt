package me.lesh.chatter.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    /** For pictures that belong to another message than the one open: their chat offers them. */
    private val keep: (List<Picture>, channel: String?, UploadTarget?, replyTo: ChatItem?) -> Unit,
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

    /**
     * Pictures being copied in: a [share] from another app, or picked or taken in the chat
     * [cameInFor] while the input there [answered] a message.
     */
    private inner class Incoming(val count: Int, val share: Boolean) {
        // The user may go on to another chat while large pictures are copied.
        val cameInFor = sendChannel()
        val answered = replyTo().takeUnless { share }

        /** What was open when they came in, which a share starts over. */
        val openBefore = openSession()

        /** The message they join; null while they are to open the send screen themselves. */
        var joins by mutableStateOf<Int?>(null)
            private set
        var takesTooLong by mutableStateOf(false)
            private set
        private var limit: Job? = null

        fun join(session: Int) {
            joins = session
            // An app that never hands its picture over must not keep the rest from being sent.
            limit = scope.launch {
                delay(LONGEST_WAIT_MS)
                takesTooLong = true
                if (openSession() == session) tellOnScreen(UiMessage(R.string.picture_still_loading, tone = PillTone.Warning))
            }
        }

        fun done() {
            limit?.cancel()
            incoming -= this
        }
    }

    private val incoming = mutableStateListOf<Incoming>()

    /** How many pictures the message open on the send screen still waits for. */
    val awaited: Int get() = openSession()?.let { open -> incoming.filter { it.joins == open && !it.takesTooLong }.sumOf { it.count } } ?: 0

    /**
     * Copies what fits into the message, one after another; each of [copies] gets whether to remove
     * the picture info and whether to shrink a picture that is too large. [leftOut] runs when some
     * do not fit. What could not be copied is named once, and the rest opens anyway.
     */
    private fun openCopied(copies: List<suspend (removeInfo: Boolean, shrink: Boolean) -> Picture>, startOver: Boolean, leftOut: () -> Unit = {}) {
        val open = if (startOver) null else openSession()
        val fits = if (open != null) room() else PictureSender.MAX_PICTURES
        // Shared again while others were copied: only the newer share opens.
        if (startOver) incoming.removeAll { it.share }
        val batch = Incoming(copies.size.coerceAtMost(fits), startOver)
        incoming += batch
        open?.let(batch::join)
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
            // Read before looking what is open, which can change meanwhile.
            val uploader = defaultUploader()
            if (batch !in incoming) return@launch copied.forEach(files::discard)
            if (copies.size > fits) leftOut()
            val onScreen = copied.isNotEmpty() && bringIn(batch, copied, uploader)
            if (onScreen) _opened.value = true
            val notice = when {
                failure != null -> UiMessage(if (failure is PictureTooLargeException) R.string.picture_too_large else R.string.picture_unreadable)
                copies.size > fits -> UiMessage(R.string.picture_limit, "${PictureSender.MAX_PICTURES}", PillTone.Warning)
                else -> null
            } ?: return@launch
            if (onScreen) tellOnScreen(notice) else tell(notice)
        }.invokeOnCompletion { batch.done() }
    }

    /** False when [copied] are not on the send screen but wait in their chat. */
    private fun bringIn(batch: Incoming, copied: List<Picture>, uploader: UploadTarget?): Boolean {
        batch.joins?.let { session ->
            // A share that started over or a close during the copy leaves nothing to join, and they are let go.
            add(copied, session)
            // The message may have made way meanwhile.
            return session == openSession()
        }
        val channel = pictureChannel(batch.cameInFor)
        // In the same chat the reply may have been cancelled meanwhile. When the picture
        // started the app, no chat was open yet; one is by now.
        val answer = (if (batch.cameInFor == null || batch.cameInFor == sendChannel()) replyTo() else batch.answered).takeUnless { batch.share }
        val open = openSession()
        if (open != null && !(batch.share && open == batch.openBefore)) {
            keep(copied, channel, uploader, answer)
            return false
        }
        open(copied, channel, uploader, answer)
        val session = openSession() ?: return true
        // What is still on its way for the same message joins this one instead of replacing it.
        incoming.filter { it != batch && it.joins == null && pictureChannel(it.cameInFor) == channel && (it.share == batch.share || it.answered?.id == answer?.id) }
            .forEach { it.join(session) }
        return true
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
