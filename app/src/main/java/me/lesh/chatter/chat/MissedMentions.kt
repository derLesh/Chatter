package me.lesh.chatter.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * The mentions never on screen in their chat, for the button that jumps to them. The
 * inbox cannot tell: it counts a mention as read once its chat is open, wherever the user reads there.
 *
 * Every window shares them, so one seen in a bubble is not missed in the app. In memory only, like
 * the chats. Mentions go by their [ChatItem.mentionKey].
 */
class MissedMentions(
    /** The active account's user id, or null for a guest; only its mentions are in [keys]. */
    owner: StateFlow<String?>,
    scope: CoroutineScope,
) {
    /** The user id each mention was for, oldest arrival first. */
    private val accounts = MutableStateFlow<Map<String, String?>>(emptyMap())
    private val seen = LinkedHashSet<String>()

    val keys: StateFlow<Set<String>> = combine(accounts, owner) { all, me -> all.filterValues { it == me }.keys }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    /**
     * [mentions] of [account] arrived in an open chat, or were still unread when theirs was opened.
     * A guest has no inbox to say so; those come as they arrive.
     */
    @Synchronized
    fun add(mentions: Collection<String>, account: String?) {
        // The chat can draw a mention before the inbox is done with it.
        val missed = mentions.filter { it !in seen }
        if (missed.isEmpty()) return
        val all = LinkedHashMap(accounts.value)
        missed.forEach { all[it] = account }
        all.keys.dropOldest(MISSED_KEPT)
        accounts.value = all
    }

    /** Messages with these [ids] were on screen. */
    @Synchronized
    fun onSeen(ids: Set<String>) {
        seen += ids
        seen.dropOldest(SEEN_REMEMBERED)
        if (accounts.value.keys.any { it in ids }) accounts.value -= ids
    }

    private fun MutableSet<String>.dropOldest(limit: Int) {
        val oldest = iterator()
        while (size > limit) {
            oldest.next()
            oldest.remove()
        }
    }

    private companion object {
        /** As many as the inbox keeps. */
        const val MISSED_KEPT = 300
        const val SEEN_REMEMBERED = 500
    }
}

/** Those of these messages that [keys] names, in the chat's order. One that was trimmed away is not among them. */
fun List<ChatItem>.missedMentions(keys: Set<String>): List<ChatItem> =
    if (keys.isEmpty()) emptyList() else filter { it.mentionKey in keys }
