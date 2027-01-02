package me.lesh.chatter.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.serialization.Serializable
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SavedReply
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.upload.Deletion
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.UploadedPicture
import java.io.File

/** A message with pictures as the send screen had it, to go on with later. */
internal data class KeptPictures(
    /** Pictures still copied in for the send screen join the message by its [PictureSender.session]. */
    val session: Int,
    /** The user id it was written as; null for a guest. */
    val account: String?,
    val pictures: List<SendingPicture>,
    val shown: Int,
    val text: TextFieldValue,
    val channel: String?,
    val replyTo: ChatItem?,
    /** The id only: the site may have another key, or be gone, by the time the message goes on. */
    val uploader: String?,
    val step: PictureStep,
    val notice: UiMessage?,
)

/** A [KeptPictures] as text, for when Android ends the app. */
@Serializable
internal class SavedPictures(
    val pictures: List<SavedPicture>,
    val shown: Int,
    val text: String,
    val channel: String?,
    val uploader: String?,
    val reply: SavedReply? = null,
    val editLost: Boolean = false,
    val account: String? = null,
) {
    /** Null once Android has cleared all its pictures from the cache. */
    fun toKept(session: Int): KeptPictures? {
        val left = pictures.mapNotNull { picture ->
            val file = File(picture.path).takeIf { it.isFile } ?: return@mapNotNull null
            SendingPicture(Picture(file, picture.type), picture.link?.let { UploadedPicture(it, picture.deletion) })
        }
        if (left.isEmpty()) return null
        return KeptPictures(
            session,
            account,
            left,
            shown.coerceIn(left.indices),
            TextFieldValue(text, TextRange(text.length)),
            channel,
            reply?.toItem(),
            uploader,
            step = if (left.all { it.uploaded != null }) PictureStep.NotSent else PictureStep.Ready,
            notice = PictureSender.EDIT_LOST.takeIf { editLost },
        )
    }

    companion object {
        /**
         * An edited picture is kept as it looks now, without the steps: they can outgrow what
         * Android keeps. A text without [room] is left out.
         */
        fun of(message: KeptPictures, room: SavedRoom) = SavedPictures(
            message.pictures.map { SavedPicture(it.picture.file.path, it.picture.type, it.uploaded?.link, it.uploaded?.deletion) },
            message.shown,
            message.text.text.takeIf { room.take(AppJson.encodeToString(it)) }.orEmpty(),
            message.channel,
            message.uploader,
            message.replyTo?.let(SavedReply::of),
            editLost = message.notice == PictureSender.EDIT_LOST,
            message.account,
        )
    }
}

@Serializable
internal class SavedPicture(
    val path: String,
    val type: String,
    val link: String? = null,
    val deletion: Deletion? = null,
)
