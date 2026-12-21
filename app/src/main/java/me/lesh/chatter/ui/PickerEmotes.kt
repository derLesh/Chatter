package me.lesh.chatter.ui

import coil3.ImageLoader
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.AppContainer
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.EmoteOwner

/** What the emote picker shows, whichever input it is open for. */
internal class PickerEmotes(
    val listed: InputEmotes,
    /** Changes with [listed] and [owners]. */
    val version: StateFlow<Int>,
    /** The channels the Twitch emotes belong to, by channel id. */
    val owners: () -> Map<String, EmoteOwner>,
    /** Every emoji the phone can draw. */
    val emoji: suspend () -> List<Emoji>,
    /** [emoji] without waiting, once they have been read; null before. */
    val emojiReady: () -> List<Emoji>?,
    val recent: StateFlow<List<String>>,
    /** Loads a channel's emotes again and the ones usable everywhere; returns when done. */
    val reload: suspend (channel: String?) -> Unit,
    val imageLoader: () -> ImageLoader,
)

internal fun AppContainer.pickerEmotes() = PickerEmotes(
    listed = InputEmotes(settings.settings, emotes.version, hiddenEmotes.hidden) { channel ->
        emotes.available(channel?.let { chat.rooms.id(it) })
    },
    version = emotes.version,
    owners = { emotes.twitchOwners },
    emoji = emoji::all,
    emojiReady = { emoji.ready },
    recent = settings.recentEmotes,
    reload = { channel -> chat.reloadEmotes(listOfNotNull(channel)).join() },
    imageLoader = { imageLoader },
)
