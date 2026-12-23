package me.lesh.chatter.channels

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import me.lesh.chatter.settings.ChannelOrder
import java.text.Collator

/**
 * The chat's pages in the order picked in the settings. The user's own order stays as it is stored
 * and decides between pages that are otherwise tied.
 */
class ChannelSorting(
    private val repository: ChannelRepository,
    order: Flow<ChannelOrder>,
    channelsWithNews: Flow<Set<String>>,
    unreadMentions: Flow<Map<String, Int>>,
    private val activePage: StateFlow<String?>,
    scope: CoroutineScope,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val pages: StateFlow<List<String>> = order.distinctUntilChanged().flatMapLatest { picked ->
        when (picked) {
            ChannelOrder.Own -> repository.pages
            ChannelOrder.Alphabetical -> alphabetical()
            ChannelOrder.Live -> liveFirst()
            ChannelOrder.Unread -> waitingFirst(channelsWithNews)
            ChannelOrder.Mentions -> waitingFirst(unreadMentions.map { it.filterValues { count -> count > 0 }.keys })
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private fun alphabetical(): Flow<List<String>> =
        combine(repository.pages, repository.groups, repository.info) { pages, groups, info ->
            val names = pages.associateWith { groups[it]?.displayName(info) ?: info[it]?.displayName ?: it }
            // Sorts "Ä" next to "A"; by character it would come after "Z".
            pages.sortedWith(compareBy(Collator.getInstance()) { names.getValue(it) })
        }

    private fun liveFirst(): Flow<List<String>> {
        val live = repository.info.map { info -> info.values.filter { it.isLive }.mapTo(HashSet()) { it.login } }
        return combine(repository.pages, repository.groups, live.distinctUntilChanged()) { pages, groups, liveNow ->
            pages.inFront { page -> groups.channelsOf(page).any { it in liveNow } }
        }
    }

    /**
     * Pages with one of the [waiting] channels first. The page being read keeps its place until it
     * is left: opening it reads it, and it would jump to the back under the reader's eyes.
     */
    private fun waitingFirst(waiting: Flow<Set<String>>): Flow<List<String>> = flow {
        var front: Set<String>? = null
        combine(
            repository.pages,
            repository.groups,
            repository.hiddenUnread,
            waiting.distinctUntilChanged(),
            activePage,
        ) { pages, groups, hidden, waitingNow, _ ->
            // Not the combined value, which may lag behind: a page turns active before it counts as read.
            val active = activePage.value
            val before = front
            val now = pages.filterTo(HashSet()) { page ->
                if (page == active && before != null) page in before
                else groups.channelsOf(page).any { it in waitingNow && it !in hidden }
            }
            front = now
            pages.inFront { it in now }
        }.collect(::emit)
    }

    private fun Map<String, ChannelGroup>.channelsOf(page: String): List<String> = this[page]?.channels ?: listOf(page)

    private fun List<String>.inFront(isFirst: (String) -> Boolean): List<String> =
        partition(isFirst).let { (first, rest) -> first + rest }
}
