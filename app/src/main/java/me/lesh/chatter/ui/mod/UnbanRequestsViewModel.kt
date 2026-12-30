package me.lesh.chatter.ui.mod

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.UnbanRequest
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.partOf

/** The open requests as last known, oldest first, null before Twitch listed any, and whether the page's load still runs. */
internal data class LoadedUnbanRequests(val list: List<UnbanRequest>?, val loading: Boolean)

/** The open unban requests of [channel], asked for again when the page opens. */
internal class UnbanRequestsViewModel(
    channel: String,
    channelInfo: StateFlow<Map<String, ChannelInfo>>,
    /** Without a list for a channel until Twitch gave one. */
    pending: StateFlow<Map<String, List<UnbanRequest>>>,
    /** Whether the login lets Chatter read and answer them; older logins do not. */
    private val loginAllows: () -> Boolean,
    /** False when Twitch did not answer. */
    load: suspend () -> Boolean,
    /** False when Twitch refused; the request is back in the list then. */
    private val resolve: suspend (request: UnbanRequest, approve: Boolean, answer: String?) -> Boolean,
    /** Outlives the page, so an answer reaches Twitch when the user leaves right after giving it. */
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    val channelName = viewModelScope.partOf(channelInfo) { it[channel]?.displayName ?: channel }

    private val loading = MutableStateFlow(loginAllows())

    val requests: StateFlow<LoadedUnbanRequests> = combine(pending, loading) { all, loading -> LoadedUnbanRequests(all[channel], loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), LoadedUnbanRequests(pending.value[channel], loading.value))

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)

    /** What did not work, for the page's pill. Without a list, the page itself says that it did not load. */
    val messages = _messages.receiveAsFlow()

    /** Asked each time: logging in again can happen over the open page. */
    val allowed: Boolean get() = loginAllows()

    init {
        if (allowed) viewModelScope.launch {
            val loaded = load()
            loading.value = false
            if (!loaded && pending.value[channel] != null) _messages.send(UiMessage(R.string.unban_requests_failed))
        }
    }

    /** Unbans the chatter of [request] or turns them down, with [answer] for them. */
    fun answer(request: UnbanRequest, approve: Boolean, answer: String?) {
        lastingScope.launch {
            if (resolve(request, approve, answer)) return@launch
            _messages.send(
                if (approve) UiMessage(R.string.unban_requests_unban_failed, fill = request.name) else UiMessage(R.string.unban_requests_answer_failed),
            )
        }
    }
}
