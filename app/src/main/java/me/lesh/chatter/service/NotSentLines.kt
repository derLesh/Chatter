package me.lesh.chatter.service

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind

/**
 * What a channel's notification keeps once its mentions are answered: Chatter's lines about messages
 * that were not sent, with the user's own between them. Empty without such a line.
 */
internal fun notSentLines(lines: List<ChatItem>): List<ChatItem> =
    if (lines.none { it.kind == MessageKind.Notice }) emptyList() else lines.filterNot { it.isMention }
