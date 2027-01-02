package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.chat.ChatStatus
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.chat.EmptyChatReason

/**
 * Why a chat page without messages has none. Null while that is not decided: until every channel on
 * it is joined and no longer loads, and while the connection is gone, which the pill tells. Put
 * together only while the page is shown, like [ChatStatuses].
 */
class EmptyChatReasons(
    private val connection: StateFlow<ChatStatus?>,
    private val joined: StateFlow<Set<String>>,
    private val historyLoading: StateFlow<Set<String>>,
    private val historyAnswered: StateFlow<Map<String, Boolean>>,
    private val settings: StateFlow<Settings>,
    private val groups: StateFlow<Map<String, ChannelGroup>>,
) {
    fun of(page: String): Flow<EmptyChatReason?> =
        combine(listOf(connection, joined, historyLoading, historyAnswered, settings, groups)) { now(page) }.distinctUntilChanged()

    fun now(page: String): EmptyChatReason? {
        val channels = groups.value.channelsOn(page)
        val decided = connection.value == null && channels.isNotEmpty() &&
            channels.all(joined.value::contains) && channels.none(historyLoading.value::contains)
        if (!decided) return null
        val answers = channels.map(historyAnswered.value::get)
        return when {
            answers.all { it == true } -> EmptyChatReason.NothingToLoad
            !settings.value.loadHistory -> EmptyChatReason.LoadingOff
            false in answers -> EmptyChatReason.LoadingFailed
            // Switched on a moment ago: the history is only asked for on the next connect.
            else -> null
        }
    }

    @Composable
    fun shownFor(page: String): EmptyChatReason? {
        val reason = remember(this, page) { of(page) }
        return reason.collectAsStateWithLifecycle(remember(reason) { now(page) }).value
    }
}
