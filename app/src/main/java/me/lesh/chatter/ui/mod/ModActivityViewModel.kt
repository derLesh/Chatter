package me.lesh.chatter.ui.mod

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ModActivityEntry
import me.lesh.chatter.ui.partOf

/** What mods did in [channel] this session. */
internal class ModActivityViewModel(
    channel: String,
    channelInfo: StateFlow<Map<String, ChannelInfo>>,
    entries: StateFlow<Map<String, List<ModActivityEntry>>>,
    /** Whether the login lets Twitch tell Chatter what mods do; older logins do not. */
    private val loginAllows: () -> Boolean,
) : ViewModel() {
    val channelName = viewModelScope.partOf(channelInfo) { it[channel]?.displayName ?: channel }

    /** Asked each time: logging in again can happen over the open page. */
    val reportedByTwitch: Boolean get() = loginAllows()

    /** Newest first. */
    val entries = viewModelScope.partOf(entries) { it[channel].orEmpty() }
}
