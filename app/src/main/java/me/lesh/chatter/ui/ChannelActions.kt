package me.lesh.chatter.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.R
import me.lesh.chatter.auth.TwitchScopes
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.displayName
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.net.HelixFollowedChannel
import me.lesh.chatter.util.runCatchingCancellable

// Adding, removing, combining and arranging channels, and what each of them notifies about.

fun MainViewModel.addChannel(name: String) {
    viewModelScope.launch {
        when (val added = c.channels.add(name)) {
            ChannelRepository.Added.NotAChannel -> tell(UiMessage(R.string.error_invalid_channel))
            ChannelRepository.Added.NoRoom -> tellIfFull(room = false)
            is ChannelRepository.Added.Channel -> {
                requestedChannel.value = added.login
                c.channels.refreshLive()
            }
        }
    }
}

/**
 * Removes a channel or combined chat (by key) and offers undo; its name, settings and places in
 * combined chats are a lot to lose to a slip.
 */
fun MainViewModel.removeChannel(page: String) {
    chatSearch.endFor(page)
    val info = c.channels.info.value
    val name = c.channels.groups.value[page]?.displayName(info) ?: info[page]?.displayName ?: page
    viewModelScope.launch {
        val removed = c.channels.remove(page) ?: return@launch
        offerUndo(Removal(name, removed))
    }
}

/** Puts back what [removal] took and scrolls to it. */
internal fun MainViewModel.undoRemoval(removal: Removal) {
    viewModelScope.launch {
        c.channels.putBack(removal.removed)
        requestedChannel.value = removal.removed.page
    }
}

/**
 * Creates a combined chat of [channels], or changes the one [key] names. A new one is opened
 * right away, like a newly added channel.
 */
fun MainViewModel.saveGroup(key: String?, name: String, channels: Collection<String>) {
    viewModelScope.launch {
        val saved = c.channels.saveGroup(key, name, channels)
        tellIfFull(room = saved != null)
        if (key == null && saved != null) requestedChannel.value = saved
    }
}

fun MainViewModel.setLiveAlert(login: String, enabled: Boolean) {
    viewModelScope.launch { c.channels.setLiveAlert(login, enabled) }
}

/** Every channel the account follows, for the live notification page; null without an answer. */
suspend fun MainViewModel.followedChannelList(): List<HelixFollowedChannel>? {
    val userId = c.auth.account?.userId ?: return null
    return runCatchingCancellable { c.helix.followedChannels(userId) }.getOrNull()
}

/**
 * Opens a channel from a live notification. The notification's single-use secret is checked off
 * the main thread; an explicit intent from another app cannot add or open a channel this way.
 */
fun MainViewModel.openLiveChannel(login: String, capability: String?) {
    viewModelScope.launch {
        if (!withContext(Dispatchers.IO) { c.liveAlerts.consumeNotification(login, capability) }) return@launch
        if (login in c.channels.channels.value) requestedChannel.value = login else addChannel(login)
    }
}

fun MainViewModel.setChannelUnreadVisible(login: String, visible: Boolean) {
    viewModelScope.launch { c.channels.setUnreadVisible(login, visible) }
}

fun MainViewModel.setChannelNotify(login: String, enabled: Boolean) {
    viewModelScope.launch { c.channels.setNotify(login, enabled) }
}

fun MainViewModel.renameChannel(login: String, name: String) {
    viewModelScope.launch { c.channels.rename(login, name) }
}

/** The Twitch name, to show what clearing a custom name restores. */
fun MainViewModel.twitchName(login: String): String = c.channels.twitchName(login)

/** Moves a channel or combined chat (by key). */
fun MainViewModel.moveChannel(page: String, delta: Int) {
    viewModelScope.launch { c.channels.move(page, delta) }
}

suspend fun MainViewModel.searchChannels(query: String): List<HelixChannelSearch> = c.channels.search(query)

/** The channels the user moderates that are not open yet; empty for guests. */
suspend fun MainViewModel.moderatedChannelsToAdd(): List<HelixChannelSearch> {
    val account = c.auth.account ?: return emptyList()
    if (!TwitchScopes.allows(account.scopes, "user:read:moderated_channels")) return emptyList()
    val open = c.channels.channels.value.toSet()
    return c.channels.moderated(account.userId).filter { it.login.lowercase() !in open }
}
