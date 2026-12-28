package me.lesh.chatter.ui.picture

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.ui.EditedFrom
import me.lesh.chatter.ui.PictureSender
import me.lesh.chatter.ui.SendingPicture
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.upload.AnimatedPictureException
import me.lesh.chatter.upload.OpenPicture
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.PictureDrawing
import me.lesh.chatter.upload.PictureEdit
import me.lesh.chatter.upload.PictureTooLargeException
import me.lesh.chatter.util.runCatchingCancellable

/**
 * Opens a picture of the send screen in the editor and puts what came out in its place. The picture
 * as it came in stays beside it until both are let go, so an edit can be taken back or carried on.
 */
internal class PictureEditing(
    private val scope: CoroutineScope,
    private val sender: PictureSender,
    private val drawing: PictureDrawing,
) {
    /** One visit to the editor. */
    class Session(val item: SendingPicture, val original: Picture, val open: OpenPicture, val editor: PictureEditor)

    private var opened by mutableStateOf<Session?>(null)

    /** Null while the editor is closed, also because its picture is gone: sent, or replaced by a new share. */
    val session: Session? get() = opened?.takeIf { it.item in sender.pictures }

    private var saving by mutableStateOf<Session?>(null)
    val isSaving: Boolean get() = saving != null && saving == session

    /** Whether the editor shows a change that is not in the picture on the send screen yet. */
    val isUnsaved: Boolean get() = session?.editor?.let { it.isChanged || it.isTyping } == true

    private var opening: Job? = null

    init {
        // Its picture can go while it is open, with a new share for one; what it holds is megabytes.
        scope.launch { snapshotFlow { session }.collect { if (it == null) opened = null } }
    }

    /** One that is online stays as it is there. */
    val canOpen: Boolean get() = !sender.isBusy && sender.pictures.getOrNull(sender.shown)?.uploaded == null

    /** Opens the picture shown large on the send screen. */
    fun open() {
        val item = sender.pictures.getOrNull(sender.shown) ?: return
        if (!canOpen || opening?.isActive == true) return
        val original = item.editedFrom?.original ?: item.picture
        opening = scope.launch {
            runCatchingCancellable { drawing.open(original) }
                .onSuccess { picture ->
                    // Sent or removed while it was read.
                    if (sender.isBusy || item !in sender.pictures) return@onSuccess
                    opened = Session(item, original, picture, PictureEditor(picture.size, item.editedFrom?.steps ?: listOf(PictureEdit())))
                }
                .onFailure {
                    AppLog.w("Upload", "A picture could not be opened in the editor", it)
                    sender.tell(UiMessage(if (it is AnimatedPictureException) R.string.picture_edit_animated else R.string.picture_unreadable))
                }
        }
    }

    /** Closes the editor and leaves the picture as it was before. */
    fun discard() {
        if (!isSaving) opened = null
    }

    fun save() {
        val session = session ?: return
        if (isSaving) return
        // A finger still on the picture has not made its stroke a step, and it must not be missing.
        session.editor.keep()
        val steps = session.editor.steps
        when {
            !session.editor.isChanged -> opened = null
            steps.last() == PictureEdit() -> {
                sender.replace(session.item, SendingPicture(session.original))
                opened = null
            }
            else -> {
                saving = session
                scope.launch {
                    try {
                        runCatchingCancellable { drawing.draw(session.original, session.open, steps.last()) }
                            .onSuccess { drawn ->
                                val edited = SendingPicture(drawn, editedFrom = EditedFrom(session.original, steps))
                                if (!sender.replace(session.item, edited)) drawing.discard(drawn)
                                close(session)
                            }
                            .onFailure {
                                AppLog.w("Upload", "An edited picture could not be saved", it)
                                if (this@PictureEditing.session == session) {
                                    sender.tell(UiMessage(if (it is PictureTooLargeException) R.string.picture_too_large else R.string.picture_edit_not_saved))
                                }
                            }
                    } finally {
                        if (saving == session) saving = null
                    }
                }
            }
        }
    }

    /** Not another one opened since. */
    private fun close(session: Session) {
        if (opened == session) opened = null
    }
}
