package me.lesh.chatter.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import me.lesh.chatter.chat.QuickFilter
import me.lesh.chatter.chat.SearchHit
import java.util.UUID

/**
 * A search of the chat [page], or of every page with [allChannels]: what was typed, narrowed by the
 * chips and by a chatter picked from the results. While not [shown] the user is looking at a
 * message it found, and a hint over the chat leads back. [key] tells one search from the next,
 * also after the app was closed in the background, so a new one starts empty and at the top.
 */
data class ChatSearchSession(
    val page: String,
    val key: String = UUID.randomUUID().toString(),
    val query: String = "",
    val allChannels: Boolean = false,
    val quickFilters: Set<QuickFilter> = emptySet(),
    val from: SearchedChatter? = null,
    val shown: Boolean = true,
)

/** A chatter the search is narrowed to: [login] to match, [name] to show on its chip. */
data class SearchedChatter(val login: String, val name: String)

/** The search of the chat, opened from the input's menu or, without an input, the page's, and the way back to it from a message it found. */
internal class ChatSearchController(private val openMessage: (channel: String, id: String) -> Unit) {
    private val _session = MutableStateFlow<ChatSearchSession?>(null)

    /** Null while there is no search. */
    val session: StateFlow<ChatSearchSession?> = _session

    /**
     * Shows the search of [page]: the one still open when it covers that page, so its words and
     * filters stay, or else a new one.
     */
    fun open(page: String) {
        _session.update { open ->
            if (open != null && (open.page == page || open.allChannels)) open.copy(shown = true)
            else ChatSearchSession(page)
        }
    }

    fun change(change: (ChatSearchSession) -> ChatSearchSession) {
        _session.update { it?.let(change) }
    }

    /** Leaves the search for the message [hit]; the hint over the chat leads back. */
    fun openHit(hit: SearchHit) {
        _session.update { it?.copy(shown = false) }
        openMessage(hit.page, hit.item.id)
    }

    fun returnTo() {
        _session.update { it?.copy(shown = true) }
    }

    /** Hides the search and keeps it for the hint, as when something else opens a chat. */
    fun hide() {
        _session.update { it?.copy(shown = false) }
    }

    fun end() {
        _session.value = null
    }

    /** Ends the search started on [page], which was removed. */
    fun endFor(page: String) {
        _session.update { search -> search?.takeIf { it.page != page } }
    }
}
