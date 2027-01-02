package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.displayName
import me.lesh.chatter.chat.Raid
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.ui.channels.ChannelSearch

/**
 * Adding, removing, combining and arranging channels. It belongs to the chat window, also when the
 * settings use it: what was just added opens there, and a removed channel ends its search there.
 */
internal class ChannelActions(
    private val scope: CoroutineScope,
    private val channels: ChannelRepository,
    private val account: () -> Account?,
    /** Whether a live notification for this channel can come from Chatter. */
    private val mayHaveNotifiedLive: suspend (login: String) -> Boolean,
    private val open: (page: String) -> Unit,
    private val endSearch: (page: String) -> Unit,
    private val offerUndo: suspend (Removal) -> Unit,
    private val tell: suspend (UiMessage) -> Unit,
) {
    private val removed = mutableSetOf<String>()

    /** What was removed since the app started and not put back, so it is not offered right away again. */
    val removedPages: Set<String> get() = removed.toSet()

    /** [found] as in [ChannelRepository.add]. */
    fun add(name: String, found: HelixChannelSearch? = null) {
        scope.launch { addAndOpen(name, found) }
    }

    /** Whether there is a chat to show now; if not, the user was told why. */
    private suspend fun addAndOpen(name: String, found: HelixChannelSearch? = null): Boolean {
        when (val added = channels.add(name, found)) {
            ChannelRepository.Added.NotAChannel -> tell(UiMessage(R.string.error_invalid_channel))
            ChannelRepository.Added.NoRoom -> tell(UiMessage(R.string.list_full))
            is ChannelRepository.Added.Channel -> {
                open(added.login)
                scope.launch { channels.refreshLive() }
                return true
            }
        }
        return false
    }

    /**
     * Opens the chat [raid] went to, adding the channel if it is not in the list. [onWent] is left
     * out when there was no room, so the raid is still on offer after making some.
     */
    fun goAlong(raid: Raid, onWent: () -> Unit) {
        scope.launch {
            if (raid.target in channels.channels.value) open(raid.target) else if (!addAndOpen(raid.target)) return@launch
            onWent()
        }
    }

    /** Adds all of [found] in this order and opens the first. */
    fun addAll(found: List<HelixChannelSearch>) {
        scope.launch {
            val results = found.map { channels.add(it.login, it) }
            if (ChannelRepository.Added.NoRoom in results) tell(UiMessage(R.string.list_full))
            val added = results.filterIsInstance<ChannelRepository.Added.Channel>()
            open(added.firstOrNull()?.login ?: return@launch)
            channels.refreshLive()
        }
    }

    /**
     * Removes a channel or combined chat (by key) and offers undo; its name, settings and places in
     * combined chats are a lot to lose to a slip.
     */
    fun remove(page: String) {
        endSearch(page)
        val info = channels.info.value
        val name = channels.groups.value[page]?.displayName(info) ?: info[page]?.displayName ?: page
        scope.launch {
            // Before the list shrinks: the empty chat window asks for it as soon as it shows.
            removed += page
            val taken = channels.remove(page) ?: return@launch
            offerUndo(Removal(name, taken))
        }
    }

    /** Puts back what [removal] took and scrolls to it. */
    fun undo(removal: Removal) {
        removed -= removal.removed.page
        scope.launch {
            channels.putBack(removal.removed)
            open(removal.removed.page)
        }
    }

    /**
     * Creates a combined chat of [members], or changes the one [key] names. A new one is opened
     * right away, like a newly added channel.
     */
    fun saveGroup(key: String?, name: String, members: Collection<String>) {
        scope.launch {
            val saved = channels.saveGroup(key, name, members)
            if (saved == null) tell(UiMessage(R.string.list_full)) else if (key == null) open(saved)
        }
    }

    /**
     * Opens a channel from a live notification. One that is not in the list is added, but only if
     * Chatter may have notified about it: any app can start Chatter with this extra. A tap can start the app,
     * so the list is waited for.
     */
    fun openLive(login: String) {
        scope.launch {
            val list = channels.savedChannels.filterNotNull().first()
            when {
                login in list -> open(login)
                mayHaveNotifiedLive(login) -> add(login)
            }
        }
    }

    fun rename(login: String, name: String) {
        scope.launch { channels.rename(login, name) }
    }

    /** The Twitch name, to show what clearing a custom name restores. */
    fun twitchName(login: String): String = channels.twitchName(login)

    /** Moves a channel or combined chat (by key). */
    fun move(page: String, delta: Int) {
        scope.launch { channels.move(page, delta) }
    }

    suspend fun search(query: String): ChannelSearch =
        if (account() == null) ChannelSearch.NeedsLogin
        else channels.search(query)?.let(ChannelSearch::Found) ?: ChannelSearch.Failed

    /** The channels the user moderates that are not open yet; empty for guests. */
    suspend fun moderatedToAdd(): List<HelixChannelSearch> {
        val account = account() ?: return emptyList()
        if (!TwitchScopes.allows(account.scopes, "user:read:moderated_channels")) return emptyList()
        val open = channels.channels.value.toSet()
        return channels.moderated(account.userId).filter { it.login.lowercase() !in open }
    }
}
