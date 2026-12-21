package me.lesh.chatter.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.ui.pill.PillTone

// The lists the user keeps: hidden emotes and badges, and saved messages.

/** Shows [emote] as its name from now on: in [channel] only, or everywhere for null. */
fun MainViewModel.hideEmote(emote: Emote, channel: String?) {
    viewModelScope.launch { tellIfFull(c.hiddenEmotes.hide(emote, channel)) }
}

fun MainViewModel.showEmote(hidden: HiddenEmote) {
    viewModelScope.launch { c.hiddenEmotes.show(hidden) }
}

/** Leaves every badge of [badge]'s kind out, in every channel. */
fun MainViewModel.hideBadge(badge: Badge) {
    viewModelScope.launch { tellIfFull(c.hiddenBadges.hide(badge)) }
}

/** Shows the kind of badge [kind] names again; see [Badge.kind]. */
fun MainViewModel.showBadge(kind: String) {
    viewModelScope.launch { c.hiddenBadges.show(kind) }
}

/** One badge of every kind loaded so far; see [me.lesh.chatter.badges.BadgeRepository.knownKinds]. */
fun MainViewModel.knownBadgeKinds(): List<Badge> = c.badges.knownKinds()

/** Keeps [item] under Inbox → Saved and says so in the chat. */
fun MainViewModel.saveMessage(item: ChatItem) {
    viewModelScope.launch {
        tell(
            if (c.saved.save(SavedMessage.of(item))) UiMessage(R.string.saved_message_done, tone = PillTone.Success)
            else UiMessage(R.string.saved_messages_full),
        )
    }
}

fun MainViewModel.unsaveMessage(id: String) {
    viewModelScope.launch { c.saved.remove(id) }
}
