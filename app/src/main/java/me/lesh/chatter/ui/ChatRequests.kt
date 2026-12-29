package me.lesh.chatter.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelRepository

/** What asking for the chat of [name], a channel that is not in the list, answers. */
internal fun notInList(name: String) = UiMessage(R.string.error_chat_not_added, name)

/**
 * Drops a request for a [page], and for the [message] in it, once the channel list does not have that
 * page: the chat would jump there whenever the channel is added again. A request for a page in the
 * list waits for the chat to show it, e.g. behind the settings or while the app starts.
 */
internal suspend fun dropUnopenable(
    page: MutableStateFlow<String?>,
    message: MutableStateFlow<MessageJump?>,
    channels: ChannelRepository,
    tell: suspend (UiMessage) -> Unit,
): Nothing = page.collectLatest { asked ->
    if (asked == null) return@collectLatest
    // Removed while its request waits, the user knows. A combined chat's key is no name to show.
    if (!channels.has(asked) && !ChannelGroup.isKey(asked)) tell(notInList(channels.info.value[asked]?.displayName ?: asked))
    channels.awaitRemoved(asked)
    message.update { jump -> jump.takeUnless { it?.channel == asked } }
    page.compareAndSet(asked, null)
}
