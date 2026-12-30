package me.lesh.chatter.ui.bubble

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.ui.Composer
import me.lesh.chatter.ui.Draft

/**
 * What was being written in bubbles, for the app to go on with. A bubble closes with its
 * notification, which the app removes when its channel is opened there. Main thread only.
 */
internal class BubbleDrafts {
    class Left(val account: String, val channel: String, val draft: Draft)

    private val open = HashSet<Composer>()

    private val _left = MutableStateFlow(emptyList<Left>())
    /** From bubbles closed for good, until [take]. */
    val left: StateFlow<List<Left>> = _left

    fun opened(bubble: Composer) {
        open += bubble
    }

    /** Not [forGood], Android keeps the text itself and gives it back to the bubble. */
    fun closed(bubble: Composer, forGood: Boolean) {
        open -= bubble
        val channel = bubble.shownPage ?: return
        if (forGood) _left.value += bubble.draftsHere().map { (account, draft) -> Left(account, channel, draft) }
    }

    fun isOpen(channel: String): Boolean = open.any { it.shownPage == channel }

    /** The accounts that have begun something in the open bubble of [channel]. */
    fun writersIn(channel: String): Set<String> =
        open.filter { it.shownPage == channel }.flatMapTo(HashSet()) { it.draftsHere().keys }

    /** Offers what is [left] to [place], which returns whether it had room for it. */
    fun take(place: (Left) -> Boolean) {
        _left.value = _left.value.filterNot(place)
    }
}
