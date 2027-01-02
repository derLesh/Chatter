package me.lesh.chatter.eventsub

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.launch
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.chat.ChatWindows
import me.lesh.chatter.chat.Rooms

/**
 * Keeps [client] subscribed to what [EventSubPlan] says the active account needs, as channels are
 * joined, looked at and roles change. Nothing while the chat connection is closed on purpose.
 */
class EventSubFeeds(
    private val client: EventSubClient,
    private val auth: AuthRepository,
    private val rooms: Rooms,
    private val windows: ChatWindows,
    /** Which joined channels go first; see [me.lesh.chatter.chat.ChatRepository.priority]. */
    private val priority: (channel: String) -> Int,
    /**
     * False while the chat connection is meant to be closed: by the user, or without channels. The
     * whisper subscription would otherwise keep a socket open with the chat closed.
     */
    private val chatOpen: Flow<Boolean>,
    private val scope: CoroutineScope,
) {
    /** With the token, so logging in to the same account again asks for what was refused before. */
    private data class Login(val userId: String, val scopes: Set<String>?, val token: String) {
        /** Leaves out the token. */
        override fun toString() = "Login(userId=$userId)"
    }

    @OptIn(FlowPreview::class)
    fun start() = scope.launch {
        val login = auth.state
            .map { (it as? AuthState.LoggedIn)?.account?.let { a -> Login(a.userId, a.scopes, a.token) } }
            .distinctUntilChanged()
        // Not held back like the rest below.
        launch { login.collect { client.switchOwner(it?.userId, it?.token) } }
        launch { rooms.modSeen.collect { channel -> rooms.id(channel)?.let(client::modSeen) } }
        // Newest first; channels stay after leaving the screen, so swiping back costs no request.
        val visited = windows.watched.scan(emptyList<String>()) { recent, shown ->
            (shown.toList() + (recent - shown)).take(EventSubPlan.MAX_VISITED)
        }
        combine(login, rooms.moderated, visited, rooms.ready, chatOpen) { account, moderated, recent, joined, open ->
            account?.let {
                if (!open) return@let it.userId to emptyList()
                it.userId to EventSubPlan.subscriptions(
                    userId = it.userId,
                    scopes = it.scopes,
                    moderated = moderated.sortedBy(priority).mapNotNull(rooms::id),
                    visited = recent.filter { ch -> ch in joined }.mapNotNull(rooms::id),
                )
            }
        }
            // Joining many channels at start changes roles one by one, and a swipe passes pages.
            // Not deduplicated: after a switch to another account and back, the same plan is needed again.
            .debounce(SETTLE_MS)
            .collect { plan -> client.update(plan?.first, plan?.second.orEmpty()) }
    }

    private companion object {
        const val SETTLE_MS = 1_000L
    }
}
