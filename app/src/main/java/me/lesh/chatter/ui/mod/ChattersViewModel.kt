package me.lesh.chatter.ui.mod

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ChatterList
import me.lesh.chatter.ui.partOf

/** The [list] Twitch gave last, null before the first one, and how the newest load stands. */
internal data class LoadedChatters(val list: ChatterList? = null, val loading: Boolean = false, val failed: Boolean = false)

/** Who is in [channel]'s chat, asked of Twitch when the page opens and on [refresh]. */
internal class ChattersViewModel(
    channel: String,
    channelInfo: StateFlow<Map<String, ChannelInfo>>,
    /** Whether the login lets Chatter list who is in a chat; older logins do not. */
    private val loginAllows: () -> Boolean,
    /** Null when Twitch did not say. */
    private val load: suspend () -> ChatterList?,
) : ViewModel() {
    val channelName = viewModelScope.partOf(channelInfo) { it[channel]?.displayName ?: channel }

    private val _chatters = MutableStateFlow(LoadedChatters())
    val chatters: StateFlow<LoadedChatters> = _chatters

    /** Asked each time: logging in again can happen over the open page. */
    val allowed: Boolean get() = loginAllows()

    init {
        refresh()
    }

    /** A load that fails keeps the list there was. */
    fun refresh() {
        if (!allowed || _chatters.value.loading) return
        _chatters.update { it.copy(loading = true) }
        viewModelScope.launch {
            val loaded = load()
            _chatters.update { LoadedChatters(loaded ?: it.list, loading = false, failed = loaded == null) }
        }
    }
}
