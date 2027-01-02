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

/**
 * What the pill over a chat page says; null while its chat just runs. Put together only while the
 * page is shown: the pager drops and makes pages with every swipe, so nothing may stay behind.
 */
class ChatStatuses(
    private val connection: StateFlow<ChatStatus?>,
    private val historyLoading: StateFlow<Set<String>>,
    private val historyFailed: StateFlow<Set<String>>,
    private val groups: StateFlow<Map<String, ChannelGroup>>,
) {
    fun of(page: String): Flow<ChatStatus?> =
        combine(connection, historyLoading, historyFailed, groups) { connection, loading, failed, groups ->
            statusOf(page, connection, loading, failed, groups)
        }.distinctUntilChanged()

    /** For the first frame, so a jump to a message knows right away whether the history is still on its way. */
    fun now(page: String): ChatStatus? =
        statusOf(page, connection.value, historyLoading.value, historyFailed.value, groups.value)

    @Composable
    fun shownFor(page: String): ChatStatus? {
        val status = remember(this, page) { of(page) }
        return status.collectAsStateWithLifecycle(remember(status) { now(page) }).value
    }

    private fun statusOf(
        page: String,
        connection: ChatStatus?,
        loading: Set<String>,
        failed: Set<String>,
        groups: Map<String, ChannelGroup>,
    ): ChatStatus? {
        val channels = groups.channelsOn(page)
        // The history first: it comes over its own connection, and a jump waits for it.
        return ChatStatus.LoadingHistory.takeIf { channels.any(loading::contains) }
            ?: connection
            ?: ChatStatus.HistoryFailed.takeIf { channels.any(failed::contains) }
    }
}

/** The channels a page shows: its own, or those of a combined chat; none once that is gone. */
internal fun Map<String, ChannelGroup>.channelsOn(page: String): List<String> =
    if (ChannelGroup.isKey(page)) this[page]?.channels.orEmpty() else listOf(page)
