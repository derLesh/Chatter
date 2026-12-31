package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment

/** A made-up message with its number as id and time. */
internal fun chatMessage(number: Int, text: String = "message $number.") = ChatItem(
    id = "$number",
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = number.toLong(),
    login = "chatter",
    displayName = "Chatter",
    text = text,
    body = MessageBody.of(listOf(Segment.Text(text))),
)
