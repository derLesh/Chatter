package me.lesh.chatter.ui

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SendResult
import me.lesh.chatter.upload.Picture
import me.lesh.chatter.upload.UploadTarget
import me.lesh.chatter.upload.UploadedPicture

/** Everything goes out at once, unseen; a test overrides what it looks at. */
internal open class QuietOutbox : Outbox, PictureOutbox {
    override var account: String? = "me"
    override fun slowSeconds(channel: String) = 0
    override suspend fun send(channel: String, text: String, replyTo: ChatItem?, sendId: String, account: String?): SendResult = SendResult.Ok
    override suspend fun upload(picture: Picture, target: UploadTarget, onProgress: (Float) -> Unit) = UploadedPicture("https://example.com/picture", null)
    override suspend fun remember(picture: Picture, uploaded: UploadedPicture, target: UploadTarget) = Unit
    override suspend fun report(result: SendResult) = Unit
    override fun discard(picture: Picture) = Unit
}
